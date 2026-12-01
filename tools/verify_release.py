"""Validate the release JAR and record full SHA-256 without launching Minecraft."""
from pathlib import Path
import hashlib
import json
import re
import struct
import zipfile

project = Path(__file__).resolve().parents[1]
version = re.search(r"^mod_version=(.+)$", (project / "gradle.properties").read_text(encoding="utf-8"), re.M).group(1).strip()
jar = project / "build/libs" / f"immortal-序衡.{version}.jar"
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
                 "com/immortaladdon/orderguard/client/DlcContentScreen.class", "com/immortaladdon/orderguard/content/ContentNet.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 3):
    required += ["com/immortaladdon/orderguard/compat/CompatibilityMonitor.class", "com/immortaladdon/orderguard/compat/BytecodeAudit.class",
                 "com/immortaladdon/orderguard/client/DlcCompatibilityScreen.class"]
if version == "0.3.4": required += ["com/immortaladdon/orderguard/compat/CompatibilityView.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 7):
    required += ["com/immortaladdon/orderguard/compat/MixinAudit.class", "com/immortaladdon/orderguard/compat/CompatPresentation.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 16):
    required += ["com/immortaladdon/orderguard/sort/LayoutOrdering.class", "com/immortaladdon/orderguard/report/LateInjections.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 17):
    required += ["com/immortaladdon/orderguard/runtime/Normalization.class",
                 "com/immortaladdon/orderguard/runtime/HostAlignment.class",
                 "com/immortaladdon/orderguard/runtime/TableOperations.class",
                 "com/immortaladdon/orderguard/sort/LayoutOrdering$Rules.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 18):
    required += ["com/immortaladdon/orderguard/runtime/SnapshotChecks.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 19):
    required += ["data/orderguard/core-profiles.json", "data/orderguard/profiles/modern.json",
                 "com/immortaladdon/orderguard/core/CoreProfiles.class", "com/immortaladdon/orderguard/core/ForgeCoreSource.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 21):
    required += ["com/immortaladdon/orderguard/runtime/TableTransaction.class", "com/immortaladdon/orderguard/table/RawState.class",
                 "com/immortaladdon/orderguard/report/LayoutIssue.class", "com/immortaladdon/orderguard/OrderGuard$LayoutLockedException.class"]
if tuple(map(int, version.split('.'))) >= (0, 3, 22):
    required += ["data/orderguard/profiles/public13.json",
                 "com/immortaladdon/orderguard/mixin/TalentCardContentMixin.class"]
with zipfile.ZipFile(jar) as archive:
    assert archive.testzip() is None, "ZIP CRC failed"
    names = archive.namelist()
    assert len(names) == len(set(names)), "duplicate ZIP entries"
    assert set(required).issubset(names), "missing required resources"
    metadata = archive.read("META-INF/mods.toml").decode("utf-8")
    assert f'version="{version}"' in metadata, "version mismatch"
    assert '${' not in metadata, "unexpanded metadata"
    assert 'modId="orderguard"' in metadata and '永生 · 序衡' in metadata, "mod identity mismatch"
    transformer = archive.read("META-INF/accesstransformer.cfg").decode("utf-8")
    assert sum(line.startswith("public-f ") for line in transformer.splitlines()) == 3, "AT fields missing"
    baseline = json.loads(archive.read("data/orderguard/baseline.json"))
    assert [len(baseline[name]) for name in ["profession", "talent", "tags", "debuff"]] == [11, 152, 13, 19], "baseline changed"
    profile_counts = {}
    if "data/orderguard/core-profiles.json" in names:
        catalog = json.loads(archive.read("data/orderguard/core-profiles.json"))
        for profile in catalog["profiles"]:
            assert profile["id"] not in profile_counts, "duplicate core profile"
            data = json.loads(archive.read(profile["resource"].lstrip("/")))
            profile_counts[profile["id"]] = {key: len(data[key]) for key in profile["counts"]}
            assert profile_counts[profile["id"]] == profile["counts"], "profile counts mismatch"
            assert len(profile["classes"]) == 4 and all(re.fullmatch("[0-9a-f]{64}", v) for v in profile["classes"].values())
            assert all(len(set(data[key])) == len(data[key]) for key in profile["counts"]), "duplicate baseline identity"
        expected_profiles = {"test3", "modern", "public13"} if tuple(map(int, version.split('.'))) >= (0, 3, 22) else {"test3", "modern"}
        if tuple(map(int, version.split("."))) >= (0, 3, 23): expected_profiles.add("public13-hotfix1")
        assert set(profile_counts) == expected_profiles, "missing or unexpected profiles"
    classes = [name for name in names if name.endswith(".class")]
    assert all(name.startswith("com/immortaladdon/orderguard/") for name in classes), "bundled dependency class"
    assert not any(name.startswith("com/immortaladdon/orderguard/validation/") for name in classes), "developer validation probe bundled in release"
    assert all(struct.unpack(">H", archive.read(name)[6:8])[0] == 61 for name in classes), "not Java 17 bytecode"
    for name in ["assets/orderguard/lang/zh_cn.json", "assets/orderguard/lang/en_us.json"]:
        assert "key.orderguard.sort" in json.loads(archive.read(name)), "key translation missing"
    if "orderguard.mixins.json" in names:
        config = json.loads(archive.read("orderguard.mixins.json"))
        source_config = json.loads((project / "src/main/resources/orderguard.mixins.json").read_text(encoding="utf-8"))
        assert config == source_config
        assert all("com/immortaladdon/orderguard/mixin/" + name + ".class" in names for name in config["mixins"])
        assert "MixinConfigs: orderguard.mixins.json" in archive.read("META-INF/MANIFEST.MF").decode("utf-8"), "mixin config not activated"
result = {
    "jar": str(jar), "version": version, "bytes": jar.stat().st_size,
    "sha256": hashlib.sha256(jar.read_bytes()).hexdigest(), "classMajor": 61,
    "classCount": len(classes), "baselineCounts": [11, 152, 13, 19],
    "requiredResources": required, "coreProfiles": profile_counts, "at": transformer, "status": "PASS",
}
prefix = {"0.3.0": "menu", "0.3.1": "content", "0.3.2": "newdlc", "0.3.3": "compat", "0.3.4": "mechanism"}.get(version, "release-" + version)
out = project / "build/audit-checks" / (prefix + "-artifact.json")
out.parent.mkdir(parents=True, exist_ok=True)
out.write_text(json.dumps(result, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(json.dumps({key: result[key] for key in ["version", "bytes", "sha256", "status"]}, ensure_ascii=False))
