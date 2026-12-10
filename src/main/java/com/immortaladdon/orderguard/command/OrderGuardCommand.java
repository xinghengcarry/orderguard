package com.immortaladdon.orderguard.command;

import com.immortaladdon.orderguard.OrderGuard;
import com.immortaladdon.orderguard.OrderGuardMod;
import com.immortaladdon.orderguard.gameplay.GameplayCommand;
import com.immortaladdon.orderguard.report.OrderReport;
import com.immortaladdon.orderguard.report.TableResult;
import com.immortaladdon.orderguard.table.Tables;
import com.immortaladdon.orderguard.sort.DlcCatalog;
import com.immortaladdon.orderguard.sort.DlcOrder;
import com.immortaladdon.orderguard.sort.DlcOrdering;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.immortaladdon.orderguard.compat.*;
import java.util.List;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraftforge.event.RegisterCommandsEvent;

/**
 * {@code /orderguard ...}：现场稽核入口。
 *
 * <p>order set/reset 只写下次加载的配置；世界开始加载后禁止重排。联机出问题时，
 * 让两边各跑一次 {@code /orderguard dump} 贴出来，谁先分叉一目了然。</p>
 */
public final class OrderGuardCommand {
    private OrderGuardCommand() {
    }

    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("orderguard")
                .then(GameplayCommand.tree())
                .then(Commands.literal("compat").requires(source -> source.hasPermission(2))
                        .executes(context -> compatibility(context.getSource(), 1))
                        .then(Commands.argument("page", IntegerArgumentType.integer(1))
                                .executes(context -> compatibility(context.getSource(), IntegerArgumentType.getInteger(context, "page")))))
                .then(Commands.literal("order")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            try {
                                reply(context.getSource(), "下次加载世界的 DLC 排序：" + DlcOrdering.editableConfig().dlcOrder);
                                for (var group : OrderGuard.catalog()) reply(context.getSource(), group.id() + " · " + group.title());
                                return 1;
                            } catch (RuntimeException failure) {
                                context.getSource().sendFailure(Component.literal("读取排序失败：" + failure.getMessage()));
                                return 0;
                            }
                        })
                        .then(Commands.literal("set")
                                .then(Commands.argument("ids", StringArgumentType.greedyString())
                                        .executes(context -> {
                                            try {
                                                var groups = OrderGuard.catalog();
                                                var ids = java.util.Arrays.asList(StringArgumentType.getString(context, "ids").trim().split("\\s+"));
                                                java.util.Set<String> valid = new java.util.HashSet<>();
                                                groups.forEach(group -> valid.add(group.id()));
                                                if (!valid.containsAll(ids) || new java.util.HashSet<>(ids).size() != ids.size())
                                                    throw new IllegalArgumentException("排序含未知或重复的 DLC 身份，请先执行 /orderguard order");
                                                var settings = DlcOrdering.editableConfig();
                                                var saved = DlcOrdering.save(DlcOrder.ordered(groups, ids), settings.dlcOrder, false);
                                                reply(context.getSource(), DlcOrdering.canApply(saved)
                                                        ? "已保存；下次加载世界应用，当前世界保持原序"
                                                        : "已保存；配置关闭了职业或天赋重排，需启用 canonical 后重启");
                                                return 1;
                                            } catch (Exception failure) {
                                                context.getSource().sendFailure(Component.literal("保存排序失败：" + failure.getMessage()));
                                                return 0;
                                            }
                                        })))
                        .then(Commands.literal("reset").executes(context -> {
                            try {
                                DlcOrdering.save(List.of(), List.of(), true);
                                reply(context.getSource(), "默认排序已保存，下次加载世界应用");
                                return 1;
                            } catch (Exception failure) {
                                context.getSource().sendFailure(Component.literal("保存排序失败：" + failure.getMessage()));
                                return 0;
                            }
                        })))
                .then(Commands.literal("status")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            var state = OrderGuard.state();
                            String line = state.label() + "  (" + state.phase() + ")";
                            reply(context.getSource(), line);
                            reply(context.getSource(), "  布局状态：" + state.status() + " · g" + state.layoutGeneration() + "/r" + state.stateRevision());
                            reply(context.getSource(), "  登录同步：" + (com.immortaladdon.orderguard.net.LayoutSync.gatherHooked()
                                    ? "主机侧已挂载" : "主机侧未挂载（仅客机按本地规则）"));
                            com.immortaladdon.orderguard.OrderGuard.AdoptOutcome adopt =
                                    state.lastAdopt();
                            if (adopt != null) {
                                reply(context.getSource(), "  主机对齐：" + adopt.message());
                            }
                            for (TableResult result : state.results()) {
                                reply(context.getSource(), "  " + result.summary());
                            }
                            for (com.immortaladdon.orderguard.report.LateInjections.Record record
                                    : state.lateInjections()) {
                                reply(context.getSource(), "  ! 迟到注入：" + record.message());
                            }
                            if (state.degraded()) {
                                reply(context.getSource(), "  ! 有表归一失败，详见 " + OrderReport.reportPath());
                            }
                            return 1;
                        }))
                .then(Commands.literal("dump")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            for (String table : Tables.ids()) {
                                dump(context.getSource(), table);
                            }
                            return 1;
                        })
                        .then(Commands.argument("table", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (String table : Tables.ids()) {
                                        builder.suggest(table);
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(context -> {
                                    dump(context.getSource(), StringArgumentType.getString(context, "table"));
                                    return 1;
                                })))
                .then(Commands.literal("verify")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            boolean drifted = OrderGuard.drifted();
                            String rejection=OrderGuard.loginRejection();
                            reply(context.getSource(), rejection != null
                                    ? rejection
                                    : "当前顺序与冻结布局一致（" + OrderGuard.label() + "）");
                            return 1;
                        }))
                .then(Commands.literal("reorder")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            if (OrderGuard.serverActive() || context.getSource().getServer().getPlayerCount() > 0) {
                                context.getSource().sendFailure(Component.literal(
                                        "世界已经开始加载，不能热重排职业和天赋；请用 /orderguard order 保存下次启动的排序后重启。"));
                                return 0;
                            }
                            OrderGuardMod.normalizeLocalLayout("command");
                            if (OrderGuard.degraded()) {
                                // normalizeLocalLayout 会吞掉异常并转成 degraded；不检查就会把失败报成成功。
                                context.getSource().sendFailure(Component.literal(
                                        "重排失败：本端布局未生效，详见 " + OrderReport.reportPath()));
                                return 0;
                            }
                            reply(context.getSource(), "完成：" + OrderGuard.label());
                            return 1;
                        }))
                .then(Commands.literal("report")
                        .requires(source -> source.hasPermission(2))
                        .executes(context -> {
                            OrderGuard.normalize("command", false);
                            reply(context.getSource(), "报告已刷新：" + OrderReport.reportPath());
                            return 1;
                        })));
    }

    private static int compatibility(CommandSourceStack source, int page) {
        try {
            CompatResult result = CompatibilityMonitor.result();
            CompatPresentation.commandLines(result, page).forEach(line -> reply(source, line));
            if (result.ready() && result.enabled()) {
                java.nio.file.Path exported = CompatReport.writeCurrent(CompatReport.path(), result);
                reply(source, (result.complete() ? "完整报告：" : "未完成检测的诊断报告：") + exported);
            }
            return 1;
        } catch (IllegalArgumentException failure) {
            source.sendFailure(Component.literal(failure.getMessage()));
            return 0;
        } catch (java.io.IOException | RuntimeException failure) {
            source.sendFailure(Component.literal("兼容报告保存失败：" + failure.getMessage()));
            return 0;
        }
    }

    private static void dump(CommandSourceStack source, String table) {
        if (Tables.byId(table) == null) {
            reply(source, "未知表：" + table + "（可用：" + String.join(", ", Tables.ids()) + "）");
            return;
        }
        var state = OrderGuard.state();
        TableResult result = state.result(table);
        reply(source, "== " + table + " · " + (result == null ? "未归一" : result.summary()) + " ==");
        List<String> lines = OrderGuard.dump(table);
        for (String line : lines) {
            reply(source, line);
        }
    }

    private static void reply(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(OrderGuardMod.PREFIX + text), false);
    }
}
