package com.immortaladdon.orderguard.net;

import com.immortaladdon.orderguard.layout.Entry;
import com.immortaladdon.orderguard.layout.Fingerprint;
import io.netty.buffer.Unpooled;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Collections;
import java.util.HashSet;
import net.minecraft.network.FriendlyByteBuf;

/**
 * 登录阶段下发的「主机布局」。
 *
 * <p>内容就是每张表的完整身份序列（有序）：主机按什么顺序排，客机就照什么顺序排。
 * 只发身份键不发序号 —— 客机本地按 key 找自己的元素，序号是排完自然得到的，
 * 这样即使客机多装/少装 DLC 也不会把序号对错人。</p>
 */
public final class LayoutPayload {
    /** 协议版本：格式变了就 +1，客机会拒收旧格式。 */
    public static final int PROTOCOL = 1;
    public static final int MAX_BYTES = 1_048_576;
    private static final int MAX_TABLES = 8;
    private static final int MAX_ENTRIES = 8192;

    public final String label;
    public final String fingerprint;
    public final Map<String, List<String>> tables;

    public LayoutPayload(String label, String fingerprint, LinkedHashMap<String, List<String>> tables) {
        this.label = label == null ? "" : label;
        this.fingerprint = fingerprint == null ? "" : fingerprint;
        LinkedHashMap<String, List<String>> copy = new LinkedHashMap<>();
        tables.forEach((id, keys) -> copy.put(id, List.copyOf(keys)));
        this.tables = Collections.unmodifiableMap(copy);
        if (copy.size() > MAX_TABLES || size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("布局载荷超过允许大小");
        }
        for (var entry : copy.entrySet()) {
            if (entry.getKey().isEmpty() || entry.getKey().length() > 64
                    || new HashSet<>(entry.getValue()).size() != entry.getValue().size()) {
                throw new IllegalArgumentException("布局表名无效或身份键重复：" + entry.getKey());
            }
            for (String key : entry.getValue()) {
                if (key.isEmpty() || key.length() > 512) {
                    throw new IllegalArgumentException("布局身份键无效");
                }
            }
        }
        if (!copy.isEmpty() && !this.fingerprint.equals(Fingerprint.hash(copy))) {
            throw new IllegalArgumentException("布局内容与载荷指纹不一致");
        }
    }

    public List<String> table(String id) {
        return tables.get(id);
    }

    public int size() {
        int total = 0;
        for (List<String> keys : tables.values()) {
            total += keys.size();
        }
        return total;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarInt(PROTOCOL);
        buf.writeUtf(label, 256);
        buf.writeUtf(fingerprint, 256);
        buf.writeVarInt(tables.size());
        for (var entry : tables.entrySet()) {
            buf.writeUtf(entry.getKey(), 64);
            List<String> keys = entry.getValue();
            buf.writeVarInt(keys.size());
            for (String key : keys) {
                buf.writeUtf(key, 512);
            }
        }
    }

    public static LayoutPayload decode(FriendlyByteBuf buf) {
        if (buf.readableBytes() > MAX_BYTES) throw new IllegalArgumentException("布局字节预算超限");
        int protocol = buf.readVarInt();
        if (protocol != PROTOCOL) {
            throw new IllegalStateException("序衡布局载荷协议不匹配：" + protocol + " != " + PROTOCOL);
        }
        String label = buf.readUtf(256);
        String fingerprint = buf.readUtf(256);
        int tableCount = buf.readVarInt();
        if (tableCount < 0 || tableCount > MAX_TABLES) {
            throw new IllegalArgumentException("布局表数量无效：" + tableCount);
        }
        LinkedHashMap<String, List<String>> tables = new LinkedHashMap<>();
        int total = 0;
        for (int i = 0; i < tableCount; i++) {
            String id = buf.readUtf(64);
            int size = buf.readVarInt();
            if (size < 0 || size > MAX_ENTRIES - total || tables.containsKey(id)) {
                throw new IllegalArgumentException("布局元素数量无效或表名重复：" + id);
            }
            total += size;
            List<String> keys = new ArrayList<>(size);
            for (int k = 0; k < size; k++) {
                keys.add(buf.readUtf(512));
            }
            tables.put(id, List.copyOf(keys));
        }
        if (buf.isReadable()) {
            throw new IllegalArgumentException("布局载荷含多余字节");
        }
        return new LayoutPayload(label, fingerprint, tables);
    }

    /** 编码成字节，便于写进登录载荷（FriendlyByteBuf 不能跨线程复用）。 */
    public byte[] toBytes() {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            encode(buf);
            byte[] out = new byte[buf.readableBytes()];
            buf.readBytes(out);
            if (out.length > MAX_BYTES) throw new IllegalArgumentException("布局字节预算超限");
            return out;
        } finally {
            buf.release();
        }
    }

    public static LayoutPayload fromBytes(byte[] data) {
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        try {
            return decode(buf);
        } finally {
            buf.release();
        }
    }

    /** 便于报告：{@code profession=15, talent=216, ...}。 */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        for (var entry : tables.entrySet()) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(entry.getKey()).append('=').append(entry.getValue().size());
        }
        return sb.toString();
    }

    /** Cache/dedup identity covers the entire encoded layout, including audit-only tables. */
    public String contractDigest() {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(toBytes()));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("JVM has no SHA-256", impossible);
        }
    }

    /** 从「冻结布局 + 指纹 + 标签」构造。 */
    public static LayoutPayload of(LinkedHashMap<String, List<String>> tables, String label, String fingerprint) {
        return new LayoutPayload(label, fingerprint, tables);
    }

    /** 空载荷（读失败时的兜底）。 */
    public static LayoutPayload empty() {
        return new LayoutPayload("", "", new LinkedHashMap<>());
    }

    /** 仅用于调试输出：第 index 条元素。 */
    public String keyAt(String table, int index) {
        List<String> keys = tables.get(table);
        if (keys == null || index < 0 || index >= keys.size()) {
            return null;
        }
        return keys.get(index);
    }

    /** 供外部按 Entry 序列构造（测试用）。 */
    public static List<String> keysOf(List<Entry> entries) {
        List<String> out = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            out.add(entry.key);
        }
        return out;
    }
}
