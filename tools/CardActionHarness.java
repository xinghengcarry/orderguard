import com.immortaladdon.orderguard.mixin.ProfessionCardActionMixin;
import com.tearhpi.immortal.profession.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import java.lang.reflect.*;
import java.util.*;

/** Executes the final release handlers with isolated player/service stubs, without initializing Minecraft. */
public final class CardActionHarness {
    private static int checks;
    private static final Method CLICK;
    private static final Field OWNER;
    static {
        try {
            CLICK = ProfessionCardActionMixin.class.getDeclaredMethod("orderguard$cardAction", Player.class, int.class, CallbackInfoReturnable.class);
            CLICK.setAccessible(true);
            OWNER = ProfessionCardActionMixin.class.getDeclaredField("owner"); OWNER.setAccessible(true);
        } catch (ReflectiveOperationException failure) { throw new ExceptionInInitializerError(failure); }
    }
    public static final class Menu extends ProfessionCardActionMixin {
        boolean cardMode = true, valid = true;
        public boolean card() { return cardMode; }
        public boolean m_6875_(Player player) { return valid; }
    }
    public static void main(String[] args) throws Exception {
        Menu menu = new Menu(); ServerPlayer owner = new ServerPlayer(); OWNER.set(menu, owner);
        List<String> nativeTags = List.copyOf(TalentRoller.TAGS);
        for (int professions : List.of(20, 21, 30, 31, 44, 64)) {
            for (int choice = 0; choice < 5; choice++) {
                var result = click(menu, owner, 20 + choice);
                check(result.isCancelled() && result.getReturnValueZ() && ProfessionService.confirmCalls == 1
                        && ProfessionService.lastChoice == choice && ProfessionService.rollCalls == 0, "card choice survives profession count " + professions);
                check(ProfessionService.syncCalls == 1, "successful choice syncs once");
            }
            for (int index = 0; index < nativeTags.size(); index++) {
                var result = click(menu, owner, 30 + index);
                check(result.isCancelled() && result.getReturnValueZ() && ProfessionService.rollCalls == 1
                        && nativeTags.get(index).equals(ProfessionService.lastTag) && ProfessionService.confirmCalls == 0,
                        "directed tag survives profession count " + professions + " / " + nativeTags.get(index));
                check(ProfessionService.syncCalls == 1, "successful tag syncs once");
            }
        }
        for (int action : List.of(Integer.MIN_VALUE, -1, 0, 19, 25, 29, 44, 59, 60, 61, 62, 63, 100, 106, 107, Integer.MAX_VALUE)) {
            check(!click(menu, owner, action).isCancelled() && idle(), "unrelated action continues in core: " + action);
        }
        menu.cardMode = false;
        for (int action : List.of(20, 21, 24, 30, 43, 60, 107))
            check(!click(menu, owner, action).isCancelled() && idle(), "profession/non-card mode stays in core");
        menu.cardMode = true;
        check(!click(menu, new ServerPlayer(), 30).isCancelled() && idle(), "foreign player cannot call the service");
        OWNER.set(menu, null);
        check(!click(menu, owner, 20).isCancelled() && idle(), "client without owner cannot mutate server state");
        OWNER.set(menu, owner); menu.valid = false;
        for (int action : List.of(20, 23, 24, 30, 43)) {
            var result = click(menu, owner, action);
            check(result.isCancelled() && !result.getReturnValueZ() && idle(), "invalid menu rejected before service");
        }
        menu.valid = true;
        for (int action : List.of(20, 23, 24, 30, 43)) {
            ProfessionService.nextResult = false;
            var result = click(menu, owner, action);
            check(result.isCancelled() && !result.getReturnValueZ() && ProfessionService.syncCalls == 0, "failed core operation is not retried or synced");
        }
        ProfessionService.nextResult = true;
        TalentRoller.TAGS = new ArrayList<>();
        for (int index = 0; index < 40; index++) TalentRoller.TAGS.add("capacity_" + index);
        check(click(menu, owner, 59).isCancelled() && "capacity_29".equals(ProfessionService.lastTag), "last unreserved tag remains usable");
        for (int action : List.of(60, 61, 62, 63, 69))
            check(!click(menu, owner, action).isCancelled() && idle(), "refresh and reserved range stay in core");
        TalentRoller.TAGS = List.of();
        check(!click(menu, owner, 30).isCancelled() && idle(), "empty tag list has no directed action");
        Method claim = Class.forName("com.immortaladdon.orderguard.mixin.TalentCardContentMixin")
                .getDeclaredMethod("orderguard$claimable", Talent.class, CompoundTag.class, CallbackInfoReturnable.class);
        claim.setAccessible(true);
        for (boolean coreEligible : List.of(false, true)) {
            var denied = new CallbackInfoReturnable<Boolean>("claim", true, coreEligible);
            claim.invoke(null, new Talent(false), new CompoundTag(), denied);
            check(denied.isCancelled() && !denied.getReturnValueZ(), "disabled pre-existing offer is rejected");
            var allowed = new CallbackInfoReturnable<Boolean>("claim", true, coreEligible);
            claim.invoke(null, new Talent(true), new CompoundTag(), allowed);
            check(!allowed.isCancelled() && allowed.getReturnValueZ() == coreEligible, "enabled offer preserves core eligibility");
        }
        var empty = new CallbackInfoReturnable<Boolean>("claim", true, false);
        claim.invoke(null, null, new CompoundTag(), empty);
        check(!empty.isCancelled(), "null offer remains subject to the core null check");
        System.out.println("CARD ACTION BYTECODE PASS (" + checks + " checks; final handlers with isolated service/player stubs)");
    }
    private static CallbackInfoReturnable<Boolean> click(Menu menu, Player player, int action) throws Exception {
        ProfessionService.reset(); var result = new CallbackInfoReturnable<Boolean>("click", true, false);
        CLICK.invoke(menu, player, action, result); return result;
    }
    private static boolean idle() { return ProfessionService.confirmCalls + ProfessionService.rollCalls + ProfessionService.syncCalls == 0; }
    private static void check(boolean ok, String label) { checks++; if (!ok) throw new AssertionError(label); }
}
