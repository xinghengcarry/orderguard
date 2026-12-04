"""Validate one final release JAR; no game launch and no installation.

The report describes static artifact checks only. Actual Mixin transformation,
client/server startup and multiplayer acceptance remain separate check groups.
"""
from pathlib import Path
import argparse
import hashlib
import json
import re
import struct
import sys
import zipfile

from core_input import DEFAULT_CORE, PROJECT, describe_core, expected_class_keys, sha256_file


TABLES = ("profession", "talent", "tags", "debuff")


def current_version():
    text = (PROJECT / "gradle.properties").read_text(encoding="utf-8")
    return re.search(r"^mod_version=(.+)$", text, re.M).group(1).strip()


def required_resources(version):
    number = tuple(map(int, version.split(".")))
    required = [
        "META-INF/mods.toml", "META-INF/accesstransformer.cfg", "data/orderguard/baseline.json",
        "com/immortaladdon/orderguard/client/DlcSortScreen.class",
        "com/immortaladdon/orderguard/client/DlcSortPreviewScreen.class",
        "com/immortaladdon/orderguard/client/SortMenuClient.class",
        "com/immortaladdon/orderguard/sort/DlcOrdering.class",
        "com/immortaladdon/orderguard/sort/DlcCatalog.class",
        "assets/orderguard/lang/zh_cn.json", "assets/orderguard/lang/en_us.json",
    ]
    if version != "0.3.0":
        required += ["orderguard.mixins.json", "com/immortaladdon/orderguard/client/OrderGuardScreen.class",
                     "com/immortaladdon/orderguard/client/DlcContentScreen.class",
                     "com/immortaladdon/orderguard/content/ContentNet.class"]
    additions = [
        ((0, 3, 3), ["compat/CompatibilityMonitor.class", "compat/BytecodeAudit.class", "client/DlcCompatibilityScreen.class"]),
        ((0, 3, 7), ["compat/MixinAudit.class", "compat/CompatPresentation.class"]),
        ((0, 3, 16), ["sort/LayoutOrdering.class", "report/LateInjections.class"]),
        ((0, 3, 17), ["runtime/Normalization.class", "runtime/HostAlignment.class", "runtime/TableOperations.class",
                     "sort/LayoutOrdering$Rules.class"]),
        ((0, 3, 18), ["runtime/SnapshotChecks.class"]),
        ((0, 3, 19), ["core/CoreProfiles.class", "core/ForgeCoreSource.class"]),
        ((0, 3, 21), ["runtime/TableTransaction.class", "table/RawState.class", "report/LayoutIssue.class",
                     "OrderGuard$LayoutLockedException.class"]),
        ((0, 3, 22), ["mixin/TalentCardContentMixin.class"]),
    ]
    for introduced, names in additions:
        if number >= introduced:
            required += ["com/immortaladdon/orderguard/" + name for name in names]
    if version == "0.3.4":
        required += ["com/immortaladdon/orderguard/compat/CompatibilityView.class"]
    if number >= (0, 3, 19):
        required += ["data/orderguard/core-profiles.json", "data/orderguard/profiles/modern.json"]
    if number >= (0, 3, 22):
        required += ["data/orderguard/profiles/public13.json"]
    return required


def class_constants(data):
    """Read classfile constants without loading/initializing any class."""
    if len(data) < 10 or data[:4] != b"\xca\xfe\xba\xbe":
        raise ValueError("invalid classfile header")
    count = struct.unpack_from(">H", data, 8)[0]
    pool = [None] * count
    offset, index = 10, 1
    while index < count:
        tag = data[offset]
        offset += 1
        if tag == 1:
            size = struct.unpack_from(">H", data, offset)[0]
            offset += 2
            pool[index] = (tag, data[offset:offset + size].decode("utf-8", errors="replace"))
            offset += size
        elif tag in (3, 4):
            offset += 4
        elif tag in (5, 6):
            offset += 8
            index += 1
        elif tag in (7, 8, 16, 19, 20):
            pool[index] = (tag, struct.unpack_from(">H", data, offset)[0])
            offset += 2
        elif tag in (9, 10, 11, 12, 17, 18):
            pool[index] = (tag, *struct.unpack_from(">HH", data, offset))
            offset += 4
        elif tag == 15:
            offset += 3
        else:
            raise ValueError("unsupported classfile constant tag: " + str(tag))
        index += 1
    strings = {value[1] for value in pool if value and value[0] == 1}
    methods = set()
    for value in pool:
        if value and value[0] in (10, 11):
            owner = pool[pool[value[1]][1]][1]
            pair = pool[value[2]]
            methods.add((owner, pool[pair[1]][1], pool[pair[2]][1]))
    return strings, methods


def validate_release(jar, core, result):
    def check(name, condition, detail):
        result["checks"].append({"name": name, "status": "PASS" if condition else "FAIL", "detail": detail})
        if not condition:
            raise ValueError(detail)

    result["core"] = describe_core(core)
    result["sourceInputs"] = [
        {"path": str((PROJECT / relative).resolve()), "sha256": sha256_file(PROJECT / relative)}
        for relative in ("gradle.properties", "src/main/java/com/immortaladdon/orderguard/core/CoreProfiles.java",
                         "src/main/resources/data/orderguard/core-profiles.json", "src/main/resources/orderguard.mixins.json")
    ]
    check("supported-core-input", result["core"]["profile"] is not None,
          "explicit input core matches a supported four-class profile")
    check("release-file", jar.is_file() and jar.suffix.lower() == ".jar", "final JAR file must exist: " + str(jar))
    result.update(bytes=jar.stat().st_size, sha256=sha256_file(jar))
    required = required_resources(result["version"])
    result["requiredResources"] = required
    with zipfile.ZipFile(jar) as archive:
        check("zip-crc", archive.testzip() is None, "all ZIP entries pass CRC")
        names = archive.namelist()
        check("unique-entries", len(names) == len(set(names)), "ZIP entries must be unique")
        missing = sorted(set(required) - set(names))
        check("required-resources", not missing, "missing required resources: " + ", ".join(missing))
        metadata = archive.read("META-INF/mods.toml").decode("utf-8")
        check("metadata-version", f'version="{result["version"]}"' in metadata and "${" not in metadata,
              "metadata version equals build version; no unresolved placeholders")
        check("metadata-identity", 'modId="orderguard"' in metadata and "永生 · 序衡" in metadata,
              "metadata identifies OrderGuard with intact UTF-8 display name")
        dependencies = re.findall(r"\[\[dependencies\.orderguard\]\]([\s\S]*?)(?=\n\[|\Z)", metadata)
        core_dependency = next((item for item in dependencies if 'modId="immortal"' in item), "")
        check("core-dependency", 'mandatory=true' in core_dependency and 'ordering="AFTER"' in core_dependency,
              "immortal remains a required dependency with AFTER ordering")
        transformer = archive.read("META-INF/accesstransformer.cfg").decode("utf-8")
        check("access-transformer", sum(line.startswith("public-f ") for line in transformer.splitlines()) == 3,
              "three managed fields retain public-f access transformation")
        result["at"] = transformer
        baseline = json.loads(archive.read("data/orderguard/baseline.json"))
        counts = [len(baseline[name]) for name in TABLES]
        check("legacy-baseline", counts == [11, 152, 13, 19], "legacy test3 baseline remains 11/152/13/19")
        result["baselineCounts"] = counts
        profile_counts, profile_details = {}, {}
        if "data/orderguard/core-profiles.json" in names:
            catalog = json.loads(archive.read("data/orderguard/core-profiles.json"))
            expected_keys = set(expected_class_keys())
            selector_strings, _ = class_constants(archive.read("com/immortaladdon/orderguard/core/CoreProfiles.class"))
            packaged_keys = {value for value in selector_strings if value.endswith(".class")}
            check("packaged-selector-class-keys", packaged_keys == expected_keys,
                  "packaged CoreProfiles class keys equal source selector keys")
            fingerprints = set()
            for profile in catalog["profiles"]:
                identity = profile["id"]
                check("profile-unique-id:" + identity, identity not in profile_counts, "unique profile id: " + identity)
                classes = profile["classes"]
                check("profile-class-keys:" + identity, set(classes) == expected_keys,
                      "profile class key set must equal CoreProfiles.CLASSES: " + identity)
                check("profile-class-sha:" + identity,
                      all(isinstance(value, str) and re.fullmatch("[0-9a-f]{64}", value) for value in classes.values()),
                      "profile uses complete lowercase SHA-256 class fingerprints: " + identity)
                fingerprint = tuple(classes[key] for key in sorted(expected_keys))
                check("profile-unique-fingerprint:" + identity, fingerprint not in fingerprints,
                      "profile fingerprint tuple must select exactly one profile: " + identity)
                fingerprints.add(fingerprint)
                check("profile-table-keys:" + identity, set(profile["counts"]) == set(TABLES),
                      "profile declares exactly the four managed tables: " + identity)
                resource = profile["resource"].lstrip("/")
                data = json.loads(archive.read(resource))
                source_data = json.loads((PROJECT / "src/main/resources" / resource).read_text(encoding="utf-8"))
                check("profile-baseline-source:" + identity, data == source_data,
                      "packaged baseline identities equal the active source resource: " + identity)
                table_details = {}
                for table in TABLES:
                    ordered = data[table]
                    check("profile-list:" + identity + "/" + table,
                          isinstance(ordered, list) and ordered and all(isinstance(key, str) and key.strip() for key in ordered)
                          and len(set(ordered)) == len(ordered) and len(ordered) == profile["counts"][table],
                          "profile identities must be unique/nonblank and match declared count: " + identity + "/" + table)
                    canonical = json.dumps(ordered, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
                    table_details[table] = {"count": len(ordered), "sha256": hashlib.sha256(canonical).hexdigest()}
                check("profile-none-zero:" + identity, data["profession"][0] == "NONE", "Profession.NONE stays at zero: " + identity)
                profile_counts[identity] = {table: table_details[table]["count"] for table in TABLES}
                profile_details[identity] = {"resource": "/" + resource, "resourceSha256": hashlib.sha256(archive.read(resource)).hexdigest(),
                                             "coreVersion": data["coreVersion"], "classes": classes,
                                             "orderedLists": table_details, "orderedListEncoding": "UTF-8 compact JSON array"}
            number = tuple(map(int, result["version"].split(".")))
            expected_profiles = {"test3", "modern"}
            if number >= (0, 3, 22):
                expected_profiles.add("public13")
            if number >= (0, 3, 23):
                expected_profiles.add("public13-hotfix1")
            check("core-profile-set", set(profile_counts) == expected_profiles,
                  "release contains exactly these profiles: " + ", ".join(sorted(expected_profiles)))
            selected = result["core"]["profile"]
            check("packaged-input-profile", selected in profile_details
                  and profile_details[selected]["classes"] == result["core"]["classes"],
                  "packaged profile agrees with the explicit input core fingerprints")
            source_catalog = json.loads((PROJECT / "src/main/resources/data/orderguard/core-profiles.json").read_text(encoding="utf-8"))
            check("profile-catalog-source", catalog == source_catalog,
                  "all packaged profile fingerprints and resources equal the active source catalog")
        result.update(coreProfiles=profile_counts, profileDetails=profile_details)
        classes = [name for name in names if name.endswith(".class")]
        check("class-namespace", bool(classes) and all(name.startswith("com/immortaladdon/orderguard/") for name in classes),
              "all classes belong to OrderGuard; dependencies must not be bundled")
        forbidden = [name for name in names if name.startswith(("tools/", "com/immortaladdon/orderguard/validation/"))
                     or name.lower().endswith((".jar", ".py", ".java", ".patch", ".log"))
                     or re.search(r"(?:^|/)(?:release-manifest|verification-manifest|initial-baseline|check-summary)(?:[.-]|$)", name.lower())]
        check("no-development-inputs", not forbidden, "development probes/tools/dependencies/manifests excluded: " + ", ".join(forbidden))
        for name in classes:
            data = archive.read(name)
            if len(data) < 8 or data[:4] != b"\xca\xfe\xba\xbe" or struct.unpack_from(">H", data, 6)[0] != 61:
                check("class-header:" + name, False, "not valid Java 17 bytecode: " + name)
        check("java17-bytecode", True, "all " + str(len(classes)) + " classfiles use Java 17 major 61")
        result.update(classMajor=61, classCount=len(classes))
        for name in ("assets/orderguard/lang/zh_cn.json", "assets/orderguard/lang/en_us.json"):
            check("translation:" + name, "key.orderguard.sort" in json.loads(archive.read(name)), "key binding translation exists: " + name)
        if "orderguard.mixins.json" in names:
            config = json.loads(archive.read("orderguard.mixins.json"))
            source_config = json.loads((PROJECT / "src/main/resources/orderguard.mixins.json").read_text(encoding="utf-8"))
            check("mixin-config-source", config == source_config, "packaged Mixin config equals the active source config")
            targets = [name for side in ("mixins", "client", "server") for name in config.get(side, [])]
            package = config["package"].replace(".", "/") + "/"
            check("mixin-classes", len(targets) == len(set(targets)) and all(package + name.replace(".", "/") + ".class" in names for name in targets),
                  "every common/client/server Mixin declaration has exactly one packaged class")
            manifest = archive.read("META-INF/MANIFEST.MF").decode("utf-8").replace("\r\n ", "").replace("\n ", "")
            activated = re.search(r"^MixinConfigs: (.+)$", manifest, re.M)
            check("mixin-activation", activated is not None and "orderguard.mixins.json" in activated.group(1).strip().split(","),
                  "manifest activates the packaged Mixin configuration")
            result["mixinCount"] = len(targets)
        anchor = "com/immortaladdon/orderguard/client/DlcSortScreen.class"
        _, methods = class_constants(archive.read(anchor))
        descriptor = "(Ljava/lang/String;)Lnet/minecraft/network/chat/MutableComponent;"
        check("release-remapping-anchor", ("net/minecraft/network/chat/Component", "m_237113_", descriptor) in methods
              and ("net/minecraft/network/chat/Component", "literal", descriptor) not in methods,
              "DlcSortScreen references the SRG Component.literal method in the final release bytecode")
        result["remappingEvidence"] = {"class": anchor, "owner": "net/minecraft/network/chat/Component", "method": "m_237113_",
                                       "scope": "Known release-bytecode anchor; actual Mixin transformation is a separate check."}


def main():
    version = current_version()
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--core", type=Path, default=DEFAULT_CORE, help="the same raw core JAR passed to the build and harnesses")
    parser.add_argument("--jar", type=Path, default=PROJECT / "build/libs" / f"immortal-序衡.{version}.jar", help="final reobfuscated release JAR")
    prefix = {"0.3.0": "menu", "0.3.1": "content", "0.3.2": "newdlc", "0.3.3": "compat", "0.3.4": "mechanism"}.get(version, "release-" + version)
    parser.add_argument("--output", type=Path, default=PROJECT / "build/audit-checks" / (prefix + "-artifact.json"), help="machine-readable PASS/FAIL report")
    args = parser.parse_args()
    jar, core, output = args.jar.resolve(), args.core.resolve(), args.output.resolve()
    result = {"status": "FAIL", "jar": str(jar), "version": version, "core": {"path": str(core)}, "checks": [],
              "scope": "Static final-artifact validation; no client/server/multiplayer execution."}
    try:
        validate_release(jar, core, result)
        result["status"] = "PASS"
    except Exception as error:
        result["error"] = type(error).__name__ + ": " + str(error)
        if not result["checks"] or result["checks"][-1]["status"] != "FAIL":
            result["checks"].append({"name": "validation-error", "status": "FAIL", "detail": result["error"]})
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps({key: result[key] for key in ("version", "bytes", "sha256", "status", "core", "error") if key in result}, ensure_ascii=False), flush=True)
    print("RELEASE REPORT", output, flush=True)
    return 0 if result["status"] == "PASS" else 1


if __name__ == "__main__":
    sys.exit(main())
