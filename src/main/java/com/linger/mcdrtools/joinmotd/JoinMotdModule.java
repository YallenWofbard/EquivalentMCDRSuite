package com.linger.mcdrtools.joinmotd;

import com.linger.mcdrtools.McdrTools;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.HashMap;
import java.util.Map;

/**
 * JoinMOTD ported to Fabric: sends a configurable welcome message when a player joins.
 * Supports & color codes and %player% / %days% placeholders.
 */
public final class JoinMotdModule {
    private static final Map<String, Long> LAST_SEEN = new HashMap<>();

    public static void register() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            try {
                sendMotd(handler.getPlayer());
            } catch (Exception e) {
                McdrTools.LOGGER.error("[MCDRTools/MOTD] 发送欢迎信息失败", e);
            }
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("motd")
                    .executes(JoinMotdModule::showMotd)
                    .then(Commands.literal("reload")
                            .requires(s -> s.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                            .executes(JoinMotdModule::reload))
            );
        });
    }

    private static void sendMotd(ServerPlayer player) {
        var cfg = McdrTools.getConfig().motd;
        if (!cfg.enabled) return;

        String name = player.getGameProfile().name();
        long now = System.currentTimeMillis();

        // rejoin cooldown
        if (cfg.rejoinCooldownMinutes > 0) {
            Long last = LAST_SEEN.get(name);
            if (last != null && (now - last) < cfg.rejoinCooldownMinutes * 60_000L) return;
        }
        LAST_SEEN.put(name, now);

        for (String line : cfg.lines) {
            player.sendSystemMessage(Component.literal(format(line, name)));
        }
    }

    private static int showMotd(CommandContext<CommandSourceStack> c) {
        var cfg = McdrTools.getConfig().motd;
        if (!cfg.enabled) {
            c.getSource().sendSuccess(() -> Component.literal("§c欢迎信息功能已关闭"), false);
            return 1;
        }
        String name = c.getSource().getEntity() instanceof ServerPlayer p
                ? p.getGameProfile().name() : "玩家";
        for (String line : cfg.lines) {
            c.getSource().sendSuccess(() -> Component.literal(format(line, name)), false);
        }
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> c) {
        McdrTools.getConfig().reload();
        c.getSource().sendSuccess(() -> Component.literal("§aMOTD 配置已重载"), false);
        return 1;
    }

    private static String format(String raw, String playerName) {
        String s = raw.replace("&", "§");
        s = s.replace("%player%", playerName);
        s = s.replace("%days%", String.valueOf(daysOnline()));
        return s;
    }

    private static int daysOnline() {
        String start = McdrTools.getConfig().motd.startDate;
        if (start == null || start.isBlank()) return 0;
        try {
            LocalDate d = LocalDate.parse(start.trim());
            long days = java.time.temporal.ChronoUnit.DAYS.between(d, LocalDate.now());
            return (int) Math.max(0, days);
        } catch (DateTimeParseException e) {
            McdrTools.LOGGER.warn("[MCDRTools/MOTD] startDate 格式错误，应为 yyyy-MM-dd: {}", start);
            return 0;
        }
    }
}
