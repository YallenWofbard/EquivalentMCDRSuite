package com.linger.mcdrtools.menu;

import com.linger.mcdrtools.McdrTools;
import com.linger.mcdrtools.config.ModConfig;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.permissions.Permissions;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * Admin control panel delivered as a clickable chat menu (no client mod needed).
 * Summon with /mcdr (admin only). Clicking a line runs or suggests a /mcdr sub-command.
 */
public final class AdminMenuModule {

    private static final int MAX_MINUTES = 10080; // 7 days
    private static final int MAX_KEEP_DAYS = 30;  // retention limit for /mcdr keep
    private static final DateTimeFormatter BACKUP_NAME_FMT = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm");

    public static void register() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            dispatcher.register(Commands.literal("mcdr")
                    .requires(s -> s.permissions().hasPermission(Permissions.COMMANDS_MODERATOR))
                    .executes(AdminMenuModule::openMenu)

                    .then(Commands.literal("interval")
                            .then(Commands.argument("minutes", IntegerArgumentType.integer(1, MAX_MINUTES))
                                    .executes(AdminMenuModule::setInterval)))

                    .then(Commands.literal("keep")
                            .then(Commands.argument("days", IntegerArgumentType.integer(1, MAX_KEEP_DAYS))
                                    .executes(AdminMenuModule::setKeep)))

                    .then(Commands.literal("tqb")
                            .then(Commands.literal("toggle").executes(AdminMenuModule::toggleTqb)))

                    .then(Commands.literal("motd")
                            .then(Commands.literal("toggle").executes(AdminMenuModule::toggleMotd)))

                    .then(Commands.literal("setdate")
                            .then(Commands.argument("date", StringArgumentType.word())
                                    .executes(AdminMenuModule::setDate)))

                    .then(Commands.literal("setdays")
                            .then(Commands.argument("days", IntegerArgumentType.integer(0, 36500))
                                    .executes(AdminMenuModule::setDays)))

                    .then(Commands.literal("days")
                            .then(Commands.literal("reset").executes(AdminMenuModule::resetDays)))

                    .then(Commands.literal("backup").executes(AdminMenuModule::backupNow))
            );
        });
    }

    private static int openMenu(CommandContext<CommandSourceStack> c) {
        ModConfig cfg = McdrTools.getConfig();
        int interval = cfg.backup.intervalMinutes;
        boolean tqbOn = cfg.backup.scheduledBackup;
        boolean motdOn = cfg.motd.enabled;
        int days = daysOnline(cfg);
        String startDate = cfg.motd.startDate == null || cfg.motd.startDate.isBlank()
                ? "未设置" : cfg.motd.startDate;

        send(c, Component.literal("§6===== §eMCDR 工具箱 §6====="));

        Component line1 = Component.literal("§7自动备份间隔: §e" + intervalText(interval) + "   ")
                .append(btn("§a[30分]", "/mcdr interval 30"))
                .append(Component.literal(" "))
                .append(btn("§a[2小时]", "/mcdr interval 120"))
                .append(Component.literal(" "))
                .append(btn("§a[6小时]", "/mcdr interval 360"))
                .append(Component.literal(" "))
                .append(btn("§a[12小时]", "/mcdr interval 720"))
                .append(Component.literal(" "))
                .append(btn("§a[24小时]", "/mcdr interval 1440"));
        send(c, line1);

        int keepDays = cfg.backup.keepDays;
        String keepLabel = keepDays == 7 ? "一周" : keepDays == 14 ? "两周" : keepDays == 30 ? "一个月" : keepDays + " 天";
        Component lineKeep = Component.literal("§7备份保留: §e近 " + keepDays + " 天 (" + keepLabel + ")   ")
                .append(btn("§a[3天]", "/mcdr keep 3"))
                .append(Component.literal(" "))
                .append(btn("§a[一周]", "/mcdr keep 7"))
                .append(Component.literal(" "))
                .append(btn("§a[两周]", "/mcdr keep 14"))
                .append(Component.literal(" "))
                .append(btn("§a[一个月]", "/mcdr keep 30"));
        send(c, lineKeep);
        send(c, Component.literal("§8每天自动备份一次，超过保留天数的旧备份会自动删除"));

        Component line2 = Component.literal("§7自动备份: " + (tqbOn ? "§a开启" : "§c关闭") + "   ")
                .append(btn(tqbOn ? "§c[关闭]" : "§a[开启]", "/mcdr tqb toggle"))
                .append(Component.literal("   "))
                .append(btn("§b[立即备份]", "/mcdr backup"));
        send(c, line2);

        send(c, Component.literal("§7开服天数: §e第 " + days + " 天 §8(起始 " + startDate + ")"));
        Component line4 = Component.literal("§7设置开服时间: ")
                .append(suggest("§b[输入开服日期]", "/mcdr setdate "))
                .append(Component.literal(" "))
                .append(suggest("§b[输入已开服天数]", "/mcdr setdays "));
        send(c, line4);
        send(c, Component.literal("§8点括号 → 命令进输入框 → 补日期(yyyy-MM-dd)或数字 → 回车"));

        Component line5 = Component.literal("§7入服欢迎: " + (motdOn ? "§a开启" : "§c关闭") + "   ")
                .append(btn(motdOn ? "§c[关闭]" : "§a[开启]", "/mcdr motd toggle"));
        send(c, line5);

        return 1;
    }

    private static Component btn(String label, String command) {
        return Component.literal(label).withStyle(Style.EMPTY
                .withClickEvent(new ClickEvent.RunCommand(command))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7点击执行: §e" + command))));
    }

    /** Clicking fills the command prefix into the chat input box (does not execute). */
    private static Component suggest(String label, String commandPrefix) {
        return Component.literal(label).withStyle(Style.EMPTY
                .withClickEvent(new ClickEvent.SuggestCommand(commandPrefix))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal("§7点击填入输入框，再补参数"))));
    }

    private static String intervalText(int minutes) {
        if (minutes >= 1440 && minutes % 1440 == 0) return (minutes / 1440) + " 天";
        if (minutes >= 60 && minutes % 60 == 0) return (minutes / 60) + " 小时";
        return minutes + " 分钟";
    }

    private static int setInterval(CommandContext<CommandSourceStack> c) {
        int minutes = IntegerArgumentType.getInteger(c, "minutes");
        ModConfig cfg = McdrTools.getConfig();
        cfg.backup.intervalMinutes = minutes;
        ModConfig.save(cfg);
        com.linger.mcdrtools.backup.BackupModule.resetTimer();
        msg(c, "§a自动备份间隔已设为 §e" + intervalText(minutes) + " §a（已保存）");
        openMenu(c);
        return 1;
    }

    /** One-click retention: daily backup + keep N days + immediately purge expired slots. */
    private static int setKeep(CommandContext<CommandSourceStack> c) {
        int days = IntegerArgumentType.getInteger(c, "days");
        ModConfig cfg = McdrTools.getConfig();
        cfg.backup.keepDays = days;
        cfg.backup.slots = days;
        cfg.backup.intervalMinutes = 1440;
        cfg.backup.scheduledBackup = true;
        ModConfig.save(cfg);

        com.linger.mcdrtools.backup.BackupModule.setScheduled(true);
        com.linger.mcdrtools.backup.BackupModule.resetTimer();
        int removed = com.linger.mcdrtools.backup.BackupModule.cleanupExpiredPublic(c.getSource().getServer());

        msg(c, "§a备份保留已设为 §e近 " + days + " 天§a（每天自动备份一次，最多保留 "
                + days + " 份，超期旧备份自动删除）"
                + (removed > 0 ? " §7· 已清理 " + removed + " 个过期槽位" : ""));
        openMenu(c);
        return 1;
    }

    private static int toggleTqb(CommandContext<CommandSourceStack> c) {
        ModConfig cfg = McdrTools.getConfig();
        cfg.backup.scheduledBackup = !cfg.backup.scheduledBackup;
        ModConfig.save(cfg);
        com.linger.mcdrtools.backup.BackupModule.setScheduled(cfg.backup.scheduledBackup);
        msg(c, "§a自动备份已" + (cfg.backup.scheduledBackup ? "§a开启" : "§c关闭"));
        openMenu(c);
        return 1;
    }

    private static int toggleMotd(CommandContext<CommandSourceStack> c) {
        ModConfig cfg = McdrTools.getConfig();
        cfg.motd.enabled = !cfg.motd.enabled;
        ModConfig.save(cfg);
        msg(c, "§a入服欢迎已" + (cfg.motd.enabled ? "§a开启" : "§c关闭"));
        openMenu(c);
        return 1;
    }

    /** Set the start DATE directly; days = today - date, computed automatically thereafter. */
    private static int setDate(CommandContext<CommandSourceStack> c) {
        String raw = StringArgumentType.getString(c, "date").trim();
        try {
            LocalDate d = LocalDate.parse(raw);
            if (d.isAfter(LocalDate.now())) {
                msg(c, "§c开服日期不能晚于今天");
                return 0;
            }
            ModConfig cfg = McdrTools.getConfig();
            cfg.motd.startDate = d.toString();
            ModConfig.save(cfg);
            msg(c, "§a开服日期已设为 §e" + d + "§a，今天是第 §e" + daysOnline(cfg)
                    + " §a天（以后自动累加，无需再改）");
            openMenu(c);
            return 1;
        } catch (DateTimeParseException e) {
            msg(c, "§c日期格式错误，应为 yyyy-MM-dd，例如 2026-01-01");
            return 0;
        }
    }

    /** Set how many days the server has been online; the start date is derived from today. */
    private static int setDays(CommandContext<CommandSourceStack> c) {
        int days = IntegerArgumentType.getInteger(c, "days");
        applyDays(c, days);
        return 1;
    }

    private static int resetDays(CommandContext<CommandSourceStack> c) {
        applyDays(c, 0);
        return 1;
    }

    private static void applyDays(CommandContext<CommandSourceStack> c, int days) {
        LocalDate start = LocalDate.now().minusDays(days);
        ModConfig cfg = McdrTools.getConfig();
        cfg.motd.startDate = start.toString();
        ModConfig.save(cfg);
        msg(c, "§a已设为开服第 §e" + days + " §a天（起始日 " + start + "，以后自动累加，无需再改）");
        openMenu(c);
    }

    private static int backupNow(CommandContext<CommandSourceStack> c) {
        msg(c, "§a正在执行手动备份...");
        String name = LocalDateTime.now().format(BACKUP_NAME_FMT) + " 手动备份";
        int result = com.linger.mcdrtools.backup.BackupModule.doBackupPublic(c.getSource().getServer(), name);
        if (result > 0) msg(c, "§a备份完成");
        else msg(c, "§c备份失败，请查看控制台日志");
        return result;
    }

    private static int daysOnline(ModConfig cfg) {
        String start = cfg.motd.startDate;
        if (start == null || start.isBlank()) return 0;
        try {
            LocalDate d = LocalDate.parse(start.trim());
            return (int) Math.max(0, ChronoUnit.DAYS.between(d, LocalDate.now()));
        } catch (Exception e) {
            return 0;
        }
    }

    private static void msg(CommandContext<CommandSourceStack> c, String text) {
        c.getSource().sendSuccess(() -> Component.literal(text), false);
    }

    private static void send(CommandContext<CommandSourceStack> c, Component text) {
        c.getSource().sendSuccess(() -> text, false);
    }
}
