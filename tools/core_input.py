"""Read-only build provenance for one explicitly selected Immortal core JAR.

Runtime compatibility still depends on CoreProfiles' raw class tuple.  The
whole-JAR SHA identifies a verification input; it is not a runtime allowlist.
"""
from pathlib import Path
import argparse
import hashlib
import json
import re
import zipfile

PROJECT = Path(__file__).resolve().parents[1]
GAME = PROJECT.parents[2] if len(PROJECT.parents) > 2 else PROJECT
DEFAULT_CORE = GAME / "mods/immortal-公测V1.3-hotfix1.jar"


def sha256_file(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _selector_constants(name, project=PROJECT):
    source = (Path(project) / "src/main/java/com/immortaladdon/orderguard/core/CoreProfiles.java").read_text(encoding="utf-8")
    match = re.search(r"\b" + re.escape(name) + r"\s*=\s*List\.of\((.*?)\);", source, re.S)
    if not match:
        raise ValueError("Cannot read CoreProfiles." + name)
    values = tuple(re.findall(r'"([^"\\]+)"', match.group(1)))
    if not values or len(values) != len(set(values)):
        raise ValueError("Invalid CoreProfiles." + name)
    return values


def expected_class_keys(project=PROJECT):
    return _selector_constants("CLASSES", project)


def profile_catalog(project=PROJECT):
    project = Path(project)
    resource_root = project / "src/main/resources"
    catalog = json.loads((resource_root / "data/orderguard/core-profiles.json").read_text(encoding="utf-8"))["profiles"]
    class_keys = set(expected_class_keys(project))
    tables = _selector_constants("TABLES", project)
    seen_ids, seen_tuples = set(), set()
    for profile in catalog:
        profile_id = profile["id"]
        if profile_id in seen_ids:
            raise ValueError("Duplicate core profile id: " + profile_id)
        seen_ids.add(profile_id)
        classes = profile["classes"]
        if set(classes) != class_keys or not all(re.fullmatch(r"[0-9a-f]{64}", value) for value in classes.values()):
            raise ValueError("Core profile class keys/signatures do not match selector: " + profile_id)
        class_tuple = tuple(classes[key] for key in expected_class_keys(project))
        if class_tuple in seen_tuples:
            raise ValueError("Duplicate core fingerprint tuple: " + profile_id)
        seen_tuples.add(class_tuple)
        if set(profile["counts"]) != set(tables):
            raise ValueError("Core profile table keys do not match selector: " + profile_id)
        baseline = json.loads((resource_root / profile["resource"].lstrip("/")).read_text(encoding="utf-8"))
        for table in tables:
            identities = baseline[table]
            if (not identities or len(identities) != profile["counts"][table]
                    or len(set(identities)) != len(identities)
                    or any(not isinstance(identity, str) or not identity.strip() for identity in identities)):
                raise ValueError("Invalid core profile baseline: " + profile_id + "/" + table)
    return catalog


def describe_core(path, *, project=PROJECT, require_supported=False):
    """Return canonical path, immutable file hashes and exact profile match.

    Unknown/mixed class tuples remain UNKNOWN.  Incomplete JARs fail explicitly;
    there is no filename, version-string or entry-count fallback.
    """
    core = Path(path).resolve(strict=True)
    if not core.is_file():
        raise FileNotFoundError(core)
    before = core.stat()
    catalog = profile_catalog(project)
    with zipfile.ZipFile(core) as archive:
        classes = {key: hashlib.sha256(archive.read(key)).hexdigest() for key in expected_class_keys(project)}
    matches = [entry for entry in catalog if entry["classes"] == classes]
    if len(matches) > 1:
        raise ValueError("Core fingerprint matches multiple profiles")
    profile = matches[0] if matches else None
    baselines = {}
    if profile:
        data = json.loads((Path(project) / "src/main/resources" / profile["resource"].lstrip("/")).read_text(encoding="utf-8"))
        for table in _selector_constants("TABLES", project):
            # Ordered identities, encoded without locale-dependent whitespace.
            encoded = json.dumps(data[table], ensure_ascii=False, separators=(",", ":")).encode("utf-8")
            baselines[table] = {"count": len(data[table]), "sha256": hashlib.sha256(encoded).hexdigest()}
    file_sha256 = sha256_file(core)
    after = core.stat()
    if (before.st_size, before.st_mtime_ns, before.st_ctime_ns) != (after.st_size, after.st_mtime_ns, after.st_ctime_ns):
        raise ValueError("Core input changed while recording provenance: " + str(core))
    result = {"path": str(core), "bytes": after.st_size, "sha256": file_sha256,
              "profile": profile["id"] if profile else None, "status": "SUPPORTED" if profile else "UNKNOWN",
              "classes": classes, "baselines": baselines}
    if require_supported and not profile:
        raise ValueError("Unsupported core class fingerprint tuple: " + str(core))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, required=True)
    parser.add_argument("--json", type=Path, help="also write the complete provenance record")
    parser.add_argument("--require-supported", action="store_true")
    args = parser.parse_args()
    result = describe_core(args.core, require_supported=args.require_supported)
    text = json.dumps(result, ensure_ascii=False, indent=2) + "\n"
    if args.json:
        args.json.parent.mkdir(parents=True, exist_ok=True)
        args.json.write_text(text, encoding="utf-8")
    print(text, end="", flush=True)


if __name__ == "__main__":
    main()
