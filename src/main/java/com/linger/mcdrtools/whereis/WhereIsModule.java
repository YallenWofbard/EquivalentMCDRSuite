package com.linger.mcdrtools.whereis;

import com.linger.mcdrtools.McdrTools;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;

/**
 * WhereIs ported to Fabric:
 *   /whereis <player>   query a player's coordinates
 *   /here               broadcast your own coordinates
 */
public final class WhereIsModule {

    public static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("whereis")
                    .then(Commands.argument("player", StringArgumentType.word())
                            .executes(WhereIsModule::whereIs))
            );
            dispatcher.register(Commands.literal("here")
                    .executes(WhereIsModule::here)
            );
        });
    }

    private static int whereIs(CommandContext<CommandSourceStack> c) {
        var cfg = McdrTools.getConfig().whereis;
        if (!cfg.enabled) {
            msg(c, "§c坐标查询功能已关闭");
            return 0;
        }
        String targetName = StringArgumentType.getString(c, "player");
        MinecraftServer server = c.getSource().getServer();
        ServerPlayer target = server.getPlayerList().getPlayerByName(targetName);

        if (target == null) {
            msg(c, "§c找不到玩家 §e" + targetName + "§c（可能不在线）");
            return 0;
        }

        boolean isOp = c.getSource().permissions().hasPermission(Permissions.COMMANDS_MODERATOR);
        if (!isOp && !cfg.allowPublicQuery) {
            msg(c, "§c你没有权限查询他人坐标");
            return 0;
        }

        Component text = buildCoordText(target);
        if (cfg.broadcastOnQuery || isOp) {
            server.getPlayerList().broadcastSystemMessage(text, false);
            applyGlow(server, target, cfg.highlightSeconds);
        } else {
            c.getSource().sendSuccess(() -> text, false);
        }
        return 1;
    }

    private static int here(CommandContext<CommandSourceStack> c) {
        if (!(c.getSource().getEntity() instanceof ServerPlayer player)) {
            msg(c, "§c请在游戏内使用此指令");
            return 0;
        }
        var cfg = McdrTools.getConfig().whereis;
        MinecraftServer server = c.getSource().getServer();
        Component text = buildCoordText(player);
        server.getPlayerList().broadcastSystemMessage(text, false);
        applyGlow(server, player, cfg.highlightSeconds);
        return 1;
    }

    /** Give the target the vanilla glowing outline (highlight). Client needs nothing installed. */
    private static void applyGlow(MinecraftServer server, ServerPlayer target, int seconds) {
        if (seconds <= 0) return;
        try {
            String name = target.getGameProfile().name();
            server.getCommands().performPrefixedCommand(
                    server.createCommandSourceStack(),
                    "effect give " + name + " minecraft:glowing " + seconds + " 0 true");
        } catch (Exception e) {
            McdrTools.LOGGER.warn("[MCDRTools/WhereIs] 高亮失败: {}", e.getMessage());
        }
    }

    private static Component buildCoordText(ServerPlayer p) {
        int x = (int) Math.floor(p.getX());
        int y = (int) Math.floor(p.getY());
        int z = (int) Math.floor(p.getZ());
        String dim = dimensionName(p.level().dimension());
        String other = netherToOverworld(x, z, dim);
        return Component.literal(String.format(
                "§b[坐标] §e%s §7位于 §6%s §7: §aX %d §7/ §aY %d §7/ §aZ %d%s",
                p.getGameProfile().name(), dim, x, y, z, other));
    }

    private static String dimensionName(net.minecraft.resources.ResourceKey<Level> key) {
        // ResourceKey.toString() contains the path, e.g. "ResourceKey[... / minecraft:the_nether]"
        String s = key.toString();
        if (s.contains("the_nether")) return "下界";
        if (s.contains("the_end")) return "末地";
        if (s.contains("overworld")) return "主世界";
        return key.toString();
    }

    private static String netherToOverworld(int x, int z, String dim) {
        if (dim.equals("下界")) {
            return String.format(" §8(主世界约 §7%d, %d§8)", x * 8, z * 8);
        } else if (dim.equals("主世界")) {
            return String.format(" §8(下界约 §7%d, %d§8)", x / 8, z / 8);
        }
        return "";
    }

    private static void msg(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text), false);
    }
}
