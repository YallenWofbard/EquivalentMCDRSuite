package com.linger.mcdrtools.backup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.linger.mcdrtools.McdrTools;
import com.linger.mcdrtools.config.ModConfig;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * QuickBackupM + TimedQBM ported to Fabric.
 *   /qb make [comment]   create a backup into slot 1 (shifts older slots)
 *   /qb back [slot]      request restore (then /qb confirm)
 *   /qb confirm          execute pending restore
 *   /qb abort            cancel pending restore
 *   /qb list             list slots
 *   /qb del <slot>       delete a slot
 *   /qb reload           reload config
 *   /tqb enable|disable|status|reset   control scheduled backup
 */
public final class BackupModule {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path ROOT = Paths.get("qb_multi");
    private static final Path WORLD = Paths.get("world");
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    /** Human-readable name for automatic backups, e.g. "2026年12月17日 21:30 自动备份". */
    private static final DateTimeFormatter AUTO_NAME_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm");

    // runtime state
    private static int pendingSlot = -1;         // slot pending restore
    private static boolean pendingRestore = false;
    private static boolean scheduledEnabled = true;
    private static long lastBackupNanos = System.nanoTime();
    private static int tickCounter = 0;

    private static ModConfig.Backup cfg() {
        return McdrTools.getConfig().backup;
    }

    // ---- public hooks for the admin chat menu (/mcdr) ----
    /** Restart the scheduled-backup countdown from now. */
    public static void resetTimer() {
        lastBackupNanos = System.nanoTime();
    }

    /** Enable or disable scheduled backup at runtime. */
    public static void setScheduled(boolean enabled) {
        scheduledEnabled = enabled;
    }

    /** Trigger a backup from another module; returns 1 on success, 0 on failure. */
    public static int doBackupPublic(MinecraftServer server, String comment) {
        return doBackup(server, comment);
    }

    /** Purge backups older than keepDays and compact the remaining slots. Returns number removed. */
    public static int cleanupExpiredPublic(MinecraftServer server) {
        try {
            int removed = cleanupAndCompact();
            if (removed > 0) {
                McdrTools.LOGGER.info("[MCDRTools/Backup] 已清理 {} 个过期备份槽位", removed);
                if (cfg().notifyPlayers && server != null) {
                    server.getPlayerList().broadcastSystemMessage(
                            Component.literal("§e[备份] 已自动清理 " + removed + " 个超过 "
                                    + cfg().keepDays + " 天的旧备份"), false);
                }
            }
            return removed;
        } catch (IOException e) {
            McdrTools.LOGGER.error("[MCDRTools/Backup] 清理过期备份异常", e);
            return 0;
        }
    }

    /** Delete expired slots by timestamp, cap by slot count, then compact into slot1..slotN. */
    private static int cleanupAndCompact() throws IOException {
        int keepDays = Math.max(1, cfg().keepDays);
        int maxSlots = Math.max(1, cfg().slots);
        LocalDateTime cutoff = LocalDateTime.now().minusDays(keepDays);

        List<SlotEntry> entries = new ArrayList<>();
        for (int i = 1; i <= 99; i++) {
            Path p = slotPath(i);
            if (!Files.exists(p.resolve("world"))) continue;
            entries.add(new SlotEntry(i, parseSlotTime(readInfo(i))));
        }

        int removed = 0;
        List<SlotEntry> survivors = new ArrayList<>();
        for (SlotEntry e : entries) {
            if (e.time != null && e.time.isBefore(cutoff)) {
                deleteRecursively(slotPath(e.slot));
                removed++;
            } else {
                survivors.add(e);
            }
        }

        // newest first; slots without a valid timestamp are retained but ranked last
        survivors.sort((a, b) -> {
            if (a.time == null && b.time == null) return Integer.compare(a.slot, b.slot);
            if (a.time == null) return 1;
            if (b.time == null) return -1;
            return b.time.compareTo(a.time);
        });
        if (survivors.size() > maxSlots) {
            for (int i = maxSlots; i < survivors.size(); i++) {
                deleteRecursively(slotPath(survivors.get(i).slot));
                removed++;
            }
            survivors = new ArrayList<>(survivors.subList(0, maxSlots));
        }

        // move through a staging directory so renumbering never overwrites a live slot
        Path stage = ROOT.resolve(".reorder");
        deleteRecursively(stage);
        Files.createDirectories(stage);
        for (SlotEntry e : survivors) {
            moveDir(slotPath(e.slot), stage.resolve("slot" + e.slot));
        }
        for (int k = 0; k < survivors.size(); k++) {
            moveDir(stage.resolve("slot" + survivors.get(k).slot), slotPath(k + 1));
        }
        deleteRecursively(stage);
        return removed;
    }

    private static LocalDateTime parseSlotTime(SlotInfo info) {
        if (info == null || info.time == null || info.time.isBlank()) return null;
        try {
            return LocalDateTime.parse(info.time.trim(), TIME_FMT);
        } catch (Exception e) {
            return null;
        }
    }

    private static final class SlotEntry {
        final int slot;
        final LocalDateTime time;
        SlotEntry(int slot, LocalDateTime time) {
            this.slot = slot;
            this.time = time;
        }
    }

    private static boolean admin(CommandSourceStack src) {
        return src.permissions().hasPermission(Permissions.COMMANDS_MODERATOR);
    }

    public static void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("qb")
                    .requires(BackupModule::admin)
                    .executes(BackupModule::help)
                    .then(Commands.literal("make")
                            .executes(c -> make(c, ""))
                            .then(Commands.argument("comment", StringArgumentType.greedyString())
                                    .executes(c -> make(c, StringArgumentType.getString(c, "comment")))))
                    .then(Commands.literal("back")
                            .executes(c -> back(c, 1))
                            .then(Commands.argument("slot", IntegerArgumentType.integer(1, 99))
                                    .executes(c -> back(c, IntegerArgumentType.getInteger(c, "slot")))))
                    .then(Commands.literal("confirm").executes(BackupModule::confirm))
                    .then(Commands.literal("abort").executes(BackupModule::abort))
                    .then(Commands.literal("list").executes(BackupModule::list))
                    .then(Commands.literal("del")
                            .then(Commands.argument("slot", IntegerArgumentType.integer(1, 99))
                                    .executes(c -> del(c, IntegerArgumentType.getInteger(c, "slot")))))
                    .then(Commands.literal("reload").executes(BackupModule::reloadCfg))
            );

            dispatcher.register(Commands.literal("tqb")
                    .requires(BackupModule::admin)
                    .executes(BackupModule::tqbStatus)
                    .then(Commands.literal("enable").executes(BackupModule::tqbEnable))
                    .then(Commands.literal("disable").executes(BackupModule::tqbDisable))
                    .then(Commands.literal("reset").executes(BackupModule::tqbReset))
                    .then(Commands.literal("status").executes(BackupModule::tqbStatus))
            );
        });

        ServerTickEvents.END_SERVER_TICK.register(BackupModule::onTick);
    }

    public static void onServerStarted(MinecraftServer server) {
        scheduledEnabled = cfg().scheduledBackup;
        lastBackupNanos = System.nanoTime();
        McdrTools.LOGGER.info("[MCDRTools/Backup] 备份模块就绪，槽位={}, 保留={}天, 定时={}分钟",
                cfg().slots, cfg().keepDays, cfg().intervalMinutes);
        cleanupExpiredPublic(server);
    }

    public static void onServerStopping(MinecraftServer server) {
        // nothing: restore is executed inline before exit
    }

    private static void onTick(MinecraftServer server) {
        tickCounter++;
        if (tickCounter < 20) return; // check once per second
        tickCounter = 0;
        if (!cfg().enabled || !scheduledEnabled) return;
        if (cfg().requireOnlinePlayers && server.getPlayerList().getPlayers().isEmpty()) return;

        long elapsedMin = (System.nanoTime() - lastBackupNanos) / 1_000_000_000L / 60L;
        if (elapsedMin >= cfg().intervalMinutes) {
            lastBackupNanos = System.nanoTime();
            String autoName = LocalDateTime.now().format(AUTO_NAME_FMT) + " 自动备份";
            McdrTools.LOGGER.info("[MCDRTools/Backup] 定时备份触发: {}", autoName);
            doBackup(server, autoName);
        }
    }

    // ---------- command handlers ----------

    private static int help(CommandContext<CommandSourceStack> c) {
        msg(c, "§6===== QuickBackupM (Fabric) =====");
        msg(c, "§e/qb make [注释] §7- 创建备份到槽位1");
        msg(c, "§e/qb back [槽位] §7- 请求回档（需 /qb confirm）");
        msg(c, "§e/qb confirm §7- 确认回档   §e/qb abort §7- 取消");
        msg(c, "§e/qb list §7- 列表   §e/qb del <槽位> §7- 删除");
        msg(c, "§e/tqb enable|disable|status|reset §7- 定时备份");
        return 1;
    }

    private static int make(CommandContext<CommandSourceStack> c, String comment) {
        int result = doBackup(c.getSource().getServer(), comment);
        if (result > 0) msg(c, "§a备份完成：" + comment);
        else msg(c, "§c备份失败，请查看控制台日志");
        return result;
    }

    private static int doBackup(MinecraftServer server, String comment) {
        try {
            if (!Files.exists(WORLD)) {
                McdrTools.LOGGER.error("[MCDRTools/Backup] 找不到 world 目录");
                return 0;
            }
            // flush world to disk first
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "save-all flush");

            Files.createDirectories(ROOT);

            Path target = slotPath(1);
            deleteRecursively(target);
            Files.createDirectories(target);

            copyWorld(WORLD, target.resolve("world"));

            SlotInfo info = new SlotInfo();
            info.comment = comment == null || comment.isEmpty() ? "手动备份" : comment;
            info.time = LocalDateTime.now().format(TIME_FMT);
            Files.writeString(target.resolve("info.json"), GSON.toJson(info));

            // purge backups older than keepDays, cap by slots, and renumber oldest->newest
            cleanupAndCompact();

            if (cfg().notifyPlayers) {
                server.getPlayerList().broadcastSystemMessage(
                        Component.literal("§a[备份] 已完成备份：" + info.comment), false);
            }
            McdrTools.LOGGER.info("[MCDRTools/Backup] 备份完成: {}", info.comment);
            return 1;
        } catch (Exception e) {
            McdrTools.LOGGER.error("[MCDRTools/Backup] 备份异常", e);
            return 0;
        }
    }

    private static int back(CommandContext<CommandSourceStack> c, int slot) {
        if (!Files.exists(slotPath(slot).resolve("world"))) {
            msg(c, "§c槽位 " + slot + " 不存在备份");
            return 0;
        }
        pendingSlot = slot;
        pendingRestore = true;
        SlotInfo info = readInfo(slot);
        msg(c, "§e已请求回档到槽位 " + slot + "（" + (info != null ? info.comment : "?") + "）");
        msg(c, "§c警告：回档将覆盖当前存档并重启服务器。确认请输入 §e/qb confirm§c，取消输入 §e/qb abort");
        return 1;
    }

    private static int confirm(CommandContext<CommandSourceStack> c) {
        if (!pendingRestore) {
            msg(c, "§c没有待确认的回档请求");
            return 0;
        }
        MinecraftServer server = c.getSource().getServer();
        int slot = pendingSlot;
        pendingRestore = false;
        pendingSlot = -1;
        return doRestore(server, slot);
    }

    private static int doRestore(MinecraftServer server, int slot) {
        try {
            Path src = slotPath(slot).resolve("world");
            if (!Files.exists(src)) {
                McdrTools.LOGGER.error("[MCDRTools/Backup] 回档源不存在: slot {}", slot);
                return 0;
            }
            // safety backup of current world into slot "overwrite"
            Path overwrite = ROOT.resolve("overwrite");
            deleteRecursively(overwrite);
            Files.createDirectories(overwrite);
            copyWorld(WORLD, overwrite.resolve("world"));
            Files.writeString(overwrite.resolve("info.json"), GSON.toJson(new SlotInfo()));

            // flush, then replace world
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "save-all flush");
            deleteRecursively(WORLD);
            copyDir(src, WORLD);

            McdrTools.LOGGER.warn("[MCDRTools/Backup] 已回档到槽位 {}，即将退出以让面板重启", slot);
            // Exit with code 1 so MCSM panel auto-restarts the server
            System.exit(1);
            return 1;
        } catch (Exception e) {
            McdrTools.LOGGER.error("[MCDRTools/Backup] 回档异常", e);
            return 0;
        }
    }

    private static int abort(CommandContext<CommandSourceStack> c) {
        if (!pendingRestore) {
            msg(c, "§c没有待取消的回档请求");
            return 0;
        }
        pendingRestore = false;
        pendingSlot = -1;
        msg(c, "§a已取消回档");
        return 1;
    }

    private static int list(CommandContext<CommandSourceStack> c) {
        msg(c, "§6===== 备份槽位 =====");
        boolean any = false;
        for (int i = 1; i <= Math.max(1, cfg().slots); i++) {
            Path p = slotPath(i);
            if (!Files.exists(p.resolve("world"))) continue;
            any = true;
            SlotInfo info = readInfo(i);
            String size;
            try {
                size = humanSize(dirSize(p.resolve("world")));
            } catch (IOException ex) {
                size = "?";
            }
            msg(c, String.format("§e[%d] §7%s  §8%s  §6%s",
                    i, info != null ? info.comment : "?", info != null ? info.time : "", size));
        }
        if (!any) msg(c, "§7暂无备份，使用 /qb make 创建");
        return 1;
    }

    private static int del(CommandContext<CommandSourceStack> c, int slot) {
        Path p = slotPath(slot);
        if (!Files.exists(p)) {
            msg(c, "§c槽位 " + slot + " 不存在");
            return 0;
        }
        try {
            deleteRecursively(p);
            msg(c, "§a已删除槽位 " + slot);
        } catch (IOException e) {
            msg(c, "§c删除失败: " + e.getMessage());
            return 0;
        }
        return 1;
    }

    private static int reloadCfg(CommandContext<CommandSourceStack> c) {
        McdrTools.getConfig().reload();
        scheduledEnabled = cfg().scheduledBackup;
        msg(c, "§a配置已重载");
        return 1;
    }

    private static int tqbEnable(CommandContext<CommandSourceStack> c) {
        scheduledEnabled = true;
        lastBackupNanos = System.nanoTime();
        msg(c, "§a定时备份已开启，间隔 " + cfg().intervalMinutes + " 分钟");
        return 1;
    }

    private static int tqbDisable(CommandContext<CommandSourceStack> c) {
        scheduledEnabled = false;
        msg(c, "§a定时备份已关闭");
        return 1;
    }

    private static int tqbReset(CommandContext<CommandSourceStack> c) {
        lastBackupNanos = System.nanoTime();
        msg(c, "§a定时器已重置");
        return 1;
    }

    private static int tqbStatus(CommandContext<CommandSourceStack> c) {
        long elapsedMin = (System.nanoTime() - lastBackupNanos) / 1_000_000_000L / 60L;
        long remain = Math.max(0, cfg().intervalMinutes - elapsedMin);
        msg(c, "§6===== TQB 定时备份 =====");
        msg(c, "§7状态: " + (scheduledEnabled ? "§a开启" : "§c关闭")
                + "§7  间隔: §e" + cfg().intervalMinutes + "§7分钟  距下次: §e" + remain + "§7分钟");
        return 1;
    }

    // ---------- helpers ----------

    private static Path slotPath(int slot) {
        return ROOT.resolve("slot" + slot);
    }

    private static SlotInfo readInfo(int slot) {
        try {
            Path f = slotPath(slot).resolve("info.json");
            if (Files.exists(f)) return GSON.fromJson(Files.readString(f), SlotInfo.class);
        } catch (Exception ignored) {
        }
        return null;
    }

    private static void msg(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    private static void copyWorld(Path from, Path to) throws IOException {
        Set<String> ignored = new HashSet<>();
        for (String s : cfg().ignoredFiles) ignored.add(s);
        copyDirFiltered(from, to, ignored);
    }

    private static void copyDir(Path from, Path to) throws IOException {
        copyDirFiltered(from, to, new HashSet<>());
    }

    private static void copyDirFiltered(Path from, Path to, Set<String> ignored) throws IOException {
        Files.createDirectories(to);
        try (Stream<Path> stream = Files.list(from)) {
            for (Path p : stream.toList()) {
                String name = p.getFileName().toString();
                if (ignored.contains(name)) continue;
                Path dest = to.resolve(name);
                if (Files.isDirectory(p)) {
                    copyDirFiltered(p, dest, ignored);
                } else if (Files.isRegularFile(p)) {
                    Files.copy(p, dest, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES);
                }
            }
        }
    }

    private static void moveDir(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) return;
        try (Stream<Path> stream = Files.walk(path)) {
            List<Path> paths = stream.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) Files.deleteIfExists(p);
        }
    }

    private static long dirSize(Path dir) throws IOException {
        try (Stream<Path> stream = Files.walk(dir)) {
            return stream.filter(Files::isRegularFile).mapToLong(p -> {
                try { return Files.size(p); } catch (IOException e) { return 0L; }
            }).sum();
        }
    }

    private static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024));
        return String.format("%.2f GB", bytes / (1024.0 * 1024 * 1024));
    }

    public static class SlotInfo {
        public String comment = "";
        public String time = "";
    }
}
