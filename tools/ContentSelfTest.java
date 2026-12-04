import com.immortaladdon.orderguard.content.*;
import com.immortaladdon.orderguard.client.presentation.SortMenuLayout;
import java.util.*;

public final class ContentSelfTest {
    private static int checks;
    public static void main(String[] args) {
        ContentState state = ContentState.parse("C:RADIANT:WEAPON\nC:TAIJI:TALENT\nP:STELLAR_AXIS\nC:THUNDER_WALKER:EVENT\nC:X:UNKNOWN\n");
        check(state.disabled("RADIANT", ContentCategory.WEAPON), "weapon category only disabled");
        check(!state.disabled("RADIANT", ContentCategory.ALL) && !state.disabled("RADIANT", ContentCategory.TALENT), "category keeps other content enabled");
        check(state.disabled("STELLAR_AXIS", ContentCategory.TALENT) && state.disabled("STELLAR_AXIS", ContentCategory.EVENT), "whole includes every category");
        check(state.mask("X") == 0 && !state.disabled(null, ContentCategory.WEAPON), "unknown and unowned content untouched");
        check(state.disabled("LEIYU", ContentCategory.EVENT) && state.disabled("THUNDER_WALKER", ContentCategory.EVENT), "historical DCR identity and queries normalize at boundary");
        check(state.mask("LEIYU") == ContentCategory.EVENT.mask, "historical identity preserves exact category mask");
        ContentState canonical = ContentState.parse("C:LEIYU:WEAPON\nC:THUNDER_WALKER:EVENT\n");
        check(canonical.mask("LEIYU") == (ContentCategory.EVENT.mask | ContentCategory.WEAPON.mask), "canonical and historical category lines merge into one profession");
        check(ContentState.parse("P:THUNDER_WALKER").disabled("LEIYU", ContentCategory.ALL), "historical whole profession controls canonical identity");
        check(ContentIdentity.canonical("THUNDER_WALKER").equals("LEIYU") && ContentIdentity.canonical("thunder_walker").equals("LEIYU"), "historical identity conversion is case insensitive");
        check(ContentIdentity.canonical("LEIYU").equals("LEIYU") && ContentIdentity.canonical("UNKNOWN").equals("UNKNOWN") && ContentIdentity.canonical(null) == null, "canonical identity preserves unknown and null inputs");
        check(ContentState.parse("C:X:ALL").mask("X") == 0, "non-DCR ALL category ignored");
        List<String> pool = List.of("base", "radiant_weapon");
        var filtered = ContentPools.filter(pool, state, id -> id.equals("base") ? null : "RADIANT", ContentCategory.WEAPON);
        check(filtered.equals(List.of("base")), "weapon-only filter applies with no whole profession disabled");
        check(ContentPools.filter(List.of("radiant_weapon"), state, id -> "RADIANT", ContentCategory.WEAPON).isEmpty(), "fully disabled pool never restored");
        check(ContentPools.filter(pool, ContentState.parse(""), id -> "RADIANT", ContentCategory.WEAPON) == pool, "unchanged pool reference retained");
        check(ContentPools.filter(pool, ContentState.parse("C:X:EVENT"), id -> { throw new AssertionError("unnecessary ownership lookup"); }, ContentCategory.WEAPON) == pool, "unrelated category bypasses ownership lookup");
        check(ContentPools.filter(null, state, id -> "RADIANT", ContentCategory.WEAPON) == null, "null extension pool preserved");
        check(ContentPools.removedAll(ContentPools.filter(List.of("radiant_weapon"), state, id -> "RADIANT", ContentCategory.WEAPON)) && !ContentPools.removedAll(List.of()), "empty reward protection applies only to explicitly removed content");
        check(ContentState.parse("P:X").anyDisabled(ContentCategory.WEAPON) && !ContentState.parse("C:X:EVENT").anyDisabled(ContentCategory.WEAPON), "active pool gate follows exact category");
        check(pool.size() == 2, "filter never mutates original pool");
        check(ContentOwners.professionOf("radiant_cultivator", "rc_staff") .equals("RADIANT"), "radiant actual namespace");
        check(ContentOwners.professionOf("immortal", "tw_weapon").equals("LEIYU"), "historical resource path resolves canonical thunder ownership");
        check(ContentOwners.professionOf("minecraft", "tw_weapon") == null, "historical resource path does not guess foreign ownership");
        check(ContentOwners.supported("LEIYU", ContentCategory.EVENT) && ContentOwners.supported("THUNDER_WALKER", ContentCategory.EVENT), "historical event support matches canonical identity");
        check(ContentOwners.supported("LEIYU", ContentCategory.WEAPON) && ContentOwners.supported("THUNDER_WALKER", ContentCategory.WEAPON), "historical weapon support matches canonical identity");
        check(ContentOwners.professionOf("immortal", "stellar_weapon").equals("STELLAR_AXIS"), "stellar ownership");
        check(ContentOwners.professionOf("immortal", "taiji_weapon").equals("TAIJI"), "taiji ownership");
        check(ContentOwners.professionOf("minecraft", "taiji_weapon") == null, "foreign namespace not guessed");
        check(ContentOwners.professionOf("immortal", "core_weapon") == null, "core weapons excluded");
        check(ContentOwners.supported("NEW_DLC", ContentCategory.TALENT) && !ContentOwners.supported("NEW_DLC", ContentCategory.EVENT), "unknown DLC gets verified controls only");
        for (int[] window : new int[][]{{8,8,304,224},{8,8,411,224},{85,43,684,394},{230,120,820,480}}) {
            SortMenuLayout layout = SortMenuLayout.within(window[0], window[1], window[2], window[3]);
            check(layout.rowY(layout.rows()-1)+32 <= layout.footerTop()-26, "core window rows fit before navigation");
            check(layout.footerTop()+20 <= window[1]+window[3]-24, "core window save and status fit");
            check(layout.pageCount(100)*layout.rows() >= 100, "all professions reachable in core window");
        }
        System.out.println("CONTENT PURE PASS (" + checks + " checks)");
    }
    private static void check(boolean ok, String name) { checks++; if (!ok) throw new AssertionError(name); }
}
