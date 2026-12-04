package com.immortaladdon.orderguard.report;

import java.util.*;

/** 诊断数据不持有活动表；报告和断线提示消费相同的不可变现场。 */
public record LayoutIssue(String code, String phase, String table, String message,
                          List<String> frozen, List<String> observed, String failureCode) {
    public LayoutIssue(String code, String phase, String table, String message,
                       List<String> frozen, List<String> observed) {
        this(code, phase, table, message, frozen, observed, code);
    }
    public LayoutIssue {
        frozen = List.copyOf(frozen); observed = List.copyOf(observed);
    }
    public String summary() { return code + (table.isBlank() ? "" : " · " + table) + "：" + message; }
    public Map<String, Object> details() {
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("code",code);data.put("failureCode",failureCode);data.put("phase",phase);data.put("table",table);data.put("message",message);
        data.put("frozen",frozen);data.put("observed",observed);
        Set<String> before=new HashSet<>(frozen), after=new HashSet<>(observed);
        data.put("added",observed.stream().filter(key->!before.contains(key)).toList());
        data.put("removed",frozen.stream().filter(key->!after.contains(key)).toList());
        int diff=0;while(diff<Math.min(frozen.size(),observed.size()) && frozen.get(diff).equals(observed.get(diff)))diff++;
        data.put("firstDifference",diff<frozen.size() || diff<observed.size()?diff:-1);
        return Collections.unmodifiableMap(data);
    }
}
