package com.immortaladdon.orderguard.table;

import java.util.*;

/** 原始容器复核按实例身份，不能把相同 id 的第三方替换当作本事务内容。 */
final class RawState {
    private RawState() { }
    static boolean same(Object[] left, Object[] right) {
        if (left.length != right.length) return false;
        for (int i = 0; i < left.length; i++) if (left[i] != right[i]) return false;
        return true;
    }
    static void requireUnchanged(boolean condition) {
        if (!condition) throw new IllegalStateException("原始容器在事务外发生变化，拒绝覆盖 DLC 数据");
    }
}
