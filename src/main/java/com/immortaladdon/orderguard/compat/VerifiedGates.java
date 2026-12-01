package com.immortaladdon.orderguard.compat;

import java.util.Map;

/** 已逐字节核验的内置选举插件及其 owner 实现；版本变动不沿用结论。 */
final class VerifiedGates {
    private record Gate(String pluginHash, String ownerHash) { }
    private static final Map<String, Gate> KNOWN = Map.of(
            "com/immortaladdon/leiyu/compat/CompatMixinPlugin",
            new Gate("fe410d95b1cbcb78fcaaa5b80b07e773dce18918a420222f8c05ebb4d276f8cd", "0b60a73a502e880fdb25cbffa0dc085fabd93291eeea6a3d2d653eac1f7863d5"),
            "com/immortaladdon/taiji/compat/CompatMixinPlugin",
            new Gate("6033779df7076b9a7dc870739e548455db54dcd5c56d5a258d8511bea99fa2a1", "43add3653d230fe0ecdebf8e8939d6629357289a8b4609acf44717e6081db9cb"),
            "com/immortaladdon/stellaraxis/compat/CompatMixinPlugin",
            new Gate("af3c346a96ee2d56f522b142f76c349d63c1843f67c58a3e99818294b6f7883f", "41e5a7a0dfae877258e549b3c6fc8c57527d70ad81fc52ded7e5761a6c0d91ad"),
            "com/immortaladdon/thunderwalker/compat/CompatMixinPlugin",
            new Gate("460d879d7fa3f9a779f165bfbc426296f87313cffbcdb36dd99fc0e374ba9352", "15337007bf3dee18ea1812bc5170f430ca14bc1b61dacee90d0f23c7f4af4784"));
    private VerifiedGates() { }
    static String classify(String plugin, Map<String, String> hashes) {
        if (plugin.isBlank()) return "";
        String name = plugin.replace('.', '/');
        Gate gate = KNOWN.get(name);
        String owner = name.substring(0, name.lastIndexOf('/') + 1) + "CompatOwner";
        if (gate != null && gate.pluginHash.equals(hashes.get(name)) && gate.ownerHash.equals(hashes.get(owner))) return "verified-election:" + name;
        return "plugin-controlled";
    }
}
