package com.immortaladdon.orderguard.gameplay;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public final class GameplayCommand {
    private GameplayCommand() { }

    public static LiteralArgumentBuilder<CommandSourceStack> tree() {
        return Commands.literal("gameplay").executes(context -> list(context.getSource()))
                .then(Commands.literal("dlc").requires(GameplayCommand::permitted)
                        .then(Commands.argument("modid", StringArgumentType.word())
                                .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(GameplayService.owners(), builder))
                                .then(Commands.literal("on").executes(context -> set(context.getSource(),
                                        StringArgumentType.getString(context, "modid"), true)))
                                .then(Commands.literal("off").executes(context -> set(context.getSource(),
                                        StringArgumentType.getString(context, "modid"), false)))))
                .then(Commands.argument("id", ResourceLocationArgument.id())
                        .requires(GameplayCommand::permitted)
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(GameplayService.ids(), builder))
                        .then(Commands.literal("on").executes(context -> set(context.getSource(),
                                ResourceLocationArgument.getId(context, "id").toString(), true)))
                        .then(Commands.literal("off").executes(context -> set(context.getSource(),
                                ResourceLocationArgument.getId(context, "id").toString(), false))));
    }

    private static int list(CommandSourceStack source) {
        var catalog = GameplayService.catalog(source.getServer());
        var rows = catalog.rows();
        if (rows.isEmpty()) source.sendSuccess(() -> Component.literal("当前没有已登记的玩法开关"), false);
        for (var provider : catalog.providers()) {
            source.sendSuccess(() -> Component.literal(provider.owner() + " · " + provider.title()
                    + (provider.enabled() ? " · 玩法已开启" : " · 玩法已关闭")), false);
        }
        for (GameplayService.Row row : rows) {
            String state = row.enabled() ? "开启" : row.preference() ? "上级关闭" : "关闭";
            String line = row.id() + " · " + row.title() + " · " + state;
            source.sendSuccess(() -> Component.literal(row.blocked().isEmpty() ? line : line + " · " + row.blocked()), false);
        }
        return rows.size();
    }

    private static boolean permitted(CommandSourceStack source) {
        return source.getEntity() instanceof ServerPlayer player ? GameplayService.permitted(player) : source.hasPermission(2);
    }

    private static int set(CommandSourceStack source, String id, boolean enabled) {
        try {
            var result = GameplayService.set(source.getServer(), permitted(source), id, enabled);
            if (result.changed()) GameplayNet.broadcast(source.getServer(), null, "");
            source.sendSuccess(() -> Component.literal(result.message()), false);
            return 1;
        } catch (IllegalArgumentException | IllegalStateException denied) {
            source.sendFailure(Component.literal(denied.getMessage()));
            return 0;
        }
    }
}
