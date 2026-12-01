package com.immortaladdon.orderguard.compat;

import java.util.*;

/** 面向玩家的简短说明；完整类名、文件名与调用点只放在详情和报告中。 */
public final class CompatPresentation {
    public record Card(String label, String title, List<String> sources, String impact, String advice,
                       CompatFinding.Level level, boolean repaired, List<CompatFinding> evidence) {
        public Card { sources = List.copyOf(sources); evidence = List.copyOf(evidence); }
    }
    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("thunderwalker", "雷狱"), Map.entry("leiyu", "雷狱"),
            Map.entry("taiji", "太极"), Map.entry("stellaraxis", "星枢"),
            Map.entry("redeemer", "救赎者"), Map.entry("duelist", "决斗者"), Map.entry("inventor", "发明家"),
            Map.entry("mydlc", "临界行者"), Map.entry("immortal_dlc_machina", "机械崛起"),
            Map.entry("immortal_dlc", "DLC 框架"), Map.entry("radiant_cultivator", "黎明使者"), Map.entry("immortaldebug", "调试台"));
    private CompatPresentation() { }
    public static String summary(CompatResult result) {
        if (!result.ready() || !result.enabled()) return result.summary();
        List<Card> cards = cards(result);
        long risk = cards.stream().filter(c -> !c.repaired() && c.level() != CompatFinding.Level.INFO).count();
        long repaired = cards.stream().filter(Card::repaired).count();
        List<String> parts = new ArrayList<>();
        if (!result.complete()) parts.add("部分检测未完成");
        if (risk > 0) parts.add(risk + " 组问题／风险");
        if (repaired > 0) parts.add("已修复 " + repaired + " 组");
        return parts.isEmpty() ? "DLC 检测范围内未发现冲突" : String.join(" · ", parts);
    }
    public static String sourceName(String source) {
        for (var entry : NAMES.entrySet()) if (source.equals(entry.getKey()) || source.startsWith(entry.getKey() + " ·")
                || source.contains("(" + entry.getKey() + " ")) return entry.getValue();
        int meta = source.indexOf(" (");
        if (meta >= 0) return source.substring(0, meta).trim();
        int file = source.indexOf(" · ");
        return file >= 0 ? source.substring(0, file).trim() : source;
    }
    public static List<String> commandLines(CompatResult result, int page) {
        List<Card> notices = cards(result).stream().filter(c -> c.evidence().stream().anyMatch(CompatFinding::needsNotice)).toList();
        int pages = Math.max(1, (notices.size() + 3) / 4);
        if (page < 1 || page > pages) throw new IllegalArgumentException("页码应为 1～" + pages);
        List<String> lines = new ArrayList<>(); lines.add(summary(result));
        if (!notices.isEmpty()) {
            lines.add("第 " + page + " / " + pages + " 页" + (page < pages ? "；下一页：/orderguard compat " + (page + 1) : ""));
            for (Card card : notices.subList((page - 1) * 4, Math.min(page * 4, notices.size()))) {
                lines.add("[" + card.label() + "] " + card.title() + (card.sources().isEmpty() ? "" : " · " + String.join("、", card.sources())));
                lines.add(card.impact() + card.advice());
            }
        }
        return List.copyOf(lines);
    }
    private static String category(CompatFinding f) {
        String code = f.code();
        if (code.contains("MIXIN:") && !code.startsWith("MIXIN_CONFIG")) return "MIXIN";
        if (code.startsWith("DUPLICATE_CLASS:")) return "CLASS";
        if (code.startsWith("ADAPTER:")) return "ADAPTER";
        if (code.startsWith("ORDINAL:") || code.startsWith("ORPHAN:") || code.startsWith("HOLES:")) return "LAYOUT";
        return code.substring(0, code.indexOf(':') >= 0 ? code.indexOf(':') : code.length());
    }
    public static List<Card> cards(CompatResult result) {
        Map<String, List<CompatFinding>> groups = new LinkedHashMap<>();
        for (CompatFinding f : result.findings()) {
            if (!f.needsNotice()) continue;
            String key = category(f) + ":" + f.level() + ":" + f.repaired() + ":" + f.needsReview() + ":" + f.sources().stream().sorted().toList();
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(f);
        }
        List<Card> cards = new ArrayList<>();
        for (List<CompatFinding> evidence : groups.values()) {
            CompatFinding f = evidence.get(0);
            String category = category(f), title = f.title(), impact, advice;
            String label = f.repaired() ? "已修复" : f.level() == CompatFinding.Level.ERROR ? "冲突" : f.needsReview() ? "待核验"
                    : f.level() == CompatFinding.Level.INFO ? "说明" : "风险";
            if (category.equals("MIXIN")) {
                title = f.code().startsWith("COORDINATED_") ? "兼容注入已协调" : f.needsReview() ? "注入可能互相影响" : "注入抢占同一功能";
                impact = f.code().startsWith("COORDINATED_") ? "多个 DLC 共用的兼容补丁已自动协调。"
                        : f.needsReview() ? "共享注入可能正常共存；是否互相影响取决于触发条件和顺序。" : "一个 DLC 的修改可能覆盖或跳过另一个 DLC。";
                advice = f.code().startsWith("COORDINATED_") ? "无需处理。" : "建议：先更新相关 DLC；若出现异常，再逐个移除并重启对比。";
                if (!f.code().startsWith("COORDINATED_")) impact = "涉及" + affected(evidence) + "。" + impact;
            } else if (category.equals("CLASS")) {
                title = "包含不同版本的同名代码"; impact = "游戏可能加载到不匹配的代码，导致功能异常。";
                advice = "建议：更新相关 DLC，检查是否安装了重复或过期的文件。";
            } else if (category.equals("ADAPTER")) {
                title = "DLC 版本与管理功能不匹配"; impact = "部分内容开关可能无法完整生效。";
                advice = "建议：更新 DLC 管理器及关联 DLC。";
            } else if (category.equals("LAYOUT")) {
                title = "内容编号或列表异常"; impact = f.repaired() ? "启动时发现的编号或缺失内容已恢复。" : "职业或天赋可能缺失、错位。";
                advice = f.repaired() ? "无需处理。" : "建议：检查 DLC 版本；打开详情查看受影响的内容。";
            } else if (category.equals("DUPLICATE_ID")) {
                title = "存在重复的职业或天赋"; impact = "同一内容编号对应多个对象，可能读到错误的内容。";
                advice = "建议：检查是否重复安装 DLC，并更新关联版本。";
            } else if (category.equals("MISSING_CORE")) {
                title = "本体内容缺失"; impact = "本体的部分内容被覆盖，或核心版本与 DLC 不匹配。";
                advice = "建议：核对本体与 DLC 版本，打开详情查看缺失内容。";
            } else {
                impact = f.repaired() ? "启动时发现的异常已修复。" : f.level() == CompatFinding.Level.ERROR ? "部分内容可能缺失或无法正常使用。"
                        : "这部分检测或功能未能完成，请查看详情。";
                advice = f.repaired() ? "无需处理。" : "建议：打开详情或报告，根据关联文件检查版本和安装情况。";
            }
            if (f.repaired() && !advice.equals("无需处理。")) advice = "无需处理。";
            if (evidence.size() > 1) title += "（" + evidence.size() + " 处）";
            cards.add(new Card(label, title, f.sources().stream().map(CompatPresentation::sourceName).distinct().sorted().toList(), impact, advice, f.level(), f.repaired(), evidence));
        }
        cards.sort(Comparator.comparing(Card::repaired).thenComparing(Card::level)
                .thenComparing(c -> c.label().equals("待核验") ? 0 : 1).thenComparing(Card::title));
        return List.copyOf(cards);
    }
    private static String affected(List<CompatFinding> evidence) {
        Set<String> areas = new LinkedHashSet<>();
        for (CompatFinding finding : evidence) {
            String code = finding.code();
            if (code.contains("TalentRoller")) areas.add("天赋抽取");
            else if (code.contains("ProfessionActive")) areas.add("职业技能");
            else if (code.contains("ProfessionSelection")) areas.add("职业选择");
            else if (code.contains("Reward") || code.contains("Combat")) areas.add("战斗与奖励");
            else if (code.contains("Shop")) areas.add("商店");
            else if (code.contains("History")) areas.add("历史记录");
            else if (code.contains("Ui") || code.contains("Screen") || code.contains("client/")) areas.add("界面显示");
            else if (code.contains("Profession")) areas.add("职业内容");
            else if (code.contains("Talent")) areas.add("天赋内容");
            else if (code.contains("Exploration") || code.contains("Room")) areas.add("探索与房间");
            else areas.add("共同修改的功能");
        }
        return String.join("、", areas.stream().limit(3).toList()) + (areas.size() > 3 ? "等功能" : "");
    }
}
