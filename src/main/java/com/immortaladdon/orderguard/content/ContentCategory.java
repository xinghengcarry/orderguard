package com.immortaladdon.orderguard.content;

/**
 * DLC 内容开关的类别掩码。
 *
 * <p>{@code ALL} 是三个具体类别的并集；具体位既用于服务端 DCR 状态，也用于客户端同步文本和网络请求，
 * 因此新增类别时必须同步调整掩码协议。</p>
 */
public enum ContentCategory {
    ALL("整职业", 7), TALENT("天赋", 1), EVENT("事件", 2), WEAPON("武器／装备", 4);
    public final String title;
    public final int mask;
    ContentCategory(String title, int mask) { this.title = title; this.mask = mask; }
}
