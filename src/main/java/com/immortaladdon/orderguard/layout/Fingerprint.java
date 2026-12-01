package com.immortaladdon.orderguard.layout;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 布局指纹：把「每张表的最终身份序列」算成一个短哈希。
 *
 * <p>它同时用于三处：</p>
 * <ul>
 *   <li>登录布局载荷：校验身份序列摘要，由客机预检并采用主机顺序；</li>
 *   <li>重启可复现性：同一台机器连续启动两次，指纹必须逐字节相同；</li>
 *   <li>报告对齐：两边出问题时直接比对 {@code logs/orderguard-report.json}。</li>
 * </ul>
 */
public final class Fingerprint {
    /** 字段分隔符：用不可打印字符，避免与内容里的逗号/竖线撞车。 */
    private static final String SEPARATOR = String.valueOf((char) 1);

    private Fingerprint() {
    }

    public static String hash(LinkedHashMap<String, List<String>> tables) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, List<String>> table : tables.entrySet()) {
            sb.append('[').append(table.getKey()).append(']').append('\n');
            List<String> keys = table.getValue();
            for (int i = 0; i < keys.size(); i++) {
                sb.append(i).append(':').append(keys.get(i)).append('\n');
            }
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", out[i]));
            }
            return "og1-" + hex;
        } catch (Exception failure) {
            // 理论上不会发生；退化成内容长度，至少还能区分大部分差异
            return "og1-len" + sb.length();
        }
    }

    /**
     * 内容签名：把「元素本身」而不是「顺序」压成一个哈希。
     *
     * <p>用途是证明重排<b>只改位置、不改内容</b>：把每个元素的
     * {@code 身份键 + 内容串}排序后再哈希 —— 顺序变了哈希不变，内容变一个字符哈希就变。
     * 重排前后各算一次，不相等即判失败（见 {@code OrderGuard}）。</p>
     *
     * <p>内容串来自各表的 {@code Entry.tieBreak}：{@code Profession} 是
     * {@code title|icon|color}，{@code Talent} 是 record 的 {@code toString()}（含全部字段），
     * 词条就是字符串本身。</p>
     */
    public static String contentHash(List<Entry> entries) {
        if (entries == null || entries.isEmpty()) {
            return "empty";
        }
        List<String> lines = new java.util.ArrayList<>(entries.size());
        for (Entry entry : entries) {
            lines.add(entry.key + SEPARATOR + entry.tieBreak);
        }
        java.util.Collections.sort(lines);
        StringBuilder sb = new StringBuilder(lines.size() * 32);
        for (String line : lines) {
            sb.append(line).append('\n');
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] out = digest.digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                hex.append(String.format("%02x", out[i]));
            }
            return "ct-" + hex;
        } catch (Exception failure) {
            return "ct-len" + sb.length();
        }
    }

    /** 适合打印的一行摘要：{@code og1[P15/T216/G13]-a1b2c3d4e5f60718}。 */
    public static String label(LinkedHashMap<String, List<String>> tables, String hash) {
        StringBuilder sb = new StringBuilder("og1[");
        boolean first = true;
        for (Map.Entry<String, List<String>> table : tables.entrySet()) {
            if (!first) {
                sb.append('/');
            }
            first = false;
            sb.append(shortName(table.getKey())).append(table.getValue().size());
        }
        sb.append("]-").append(hash.substring(hash.indexOf('-') + 1));
        return sb.toString();
    }

    private static String shortName(String table) {
        return switch (table) {
            case "profession" -> "P";
            case "talent" -> "T";
            case "tags" -> "G";
            case "debuff" -> "D";
            default -> table;
        };
    }
}
