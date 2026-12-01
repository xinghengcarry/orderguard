package com.immortaladdon.orderguard.sort;

import java.util.List;

/** 一个可排序的 DLC 职业及其扩展天赋；只保存身份键。 */
public record DlcGroup(String id, String title, List<String> professions, List<String> talents) {
    public DlcGroup {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("DLC 身份为空");
        title = title == null || title.isBlank() ? id : title;
        professions = List.copyOf(professions);
        talents = List.copyOf(talents);
    }
}
