package com.linger.mcdrtools.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.linger.mcdrtools.McdrTools;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDate;

/**
 * Unified configuration for all MCDR Tools modules.
 * Stored at config/mcdrtools.json relative to the server working directory.
 */
public class ModConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final Path CONFIG_PATH = Paths.get("config", "mcdrtools.json");

    public Backup backup = new Backup();
    public Motd motd = new Motd();
    public WhereIs whereis = new WhereIs();

    public static class Backup {
        public boolean enabled = true;
        /** number of backup slots (like QuickBackupM); default 7 = one week of daily backups */
        public int slots = 7;
        /** keep backups newer than this many days; older slots are deleted automatically */
        public int keepDays = 7;
        /** scheduled backup (TQB) enabled */
        public boolean scheduledBackup = true;
        /** minutes between automatic backups (default 1440 = once per day) */
        public int intervalMinutes = 1440;
        /** only auto-backup when at least one player is online */
        public boolean requireOnlinePlayers = false;
        /** files skipped while copying (session.lock etc.) */
        public String[] ignoredFiles = {"session.lock"};
        /** disable world auto-save temporarily while backing up */
        public boolean turnOffAutoSave = true;
        /** seconds of countdown before a restore actually happens (0 = instant) */
        public int restoreCountdownSeconds = 10;
        /** broadcast backup progress to all players */
        public boolean notifyPlayers = true;
    }

    public static class Motd {
        public boolean enabled = true;
        /** welcome lines sent when a player joins; supports & color codes and placeholders */
        public String[] lines = {
                "&e========== &b§l欢迎回来&r &e==========",
                "&a欢迎 &e%player% &a回到服务器！",
                "&7本服已开启 &c%days% &7天",
                "&7输入 &e/help &7查看指令",
                "&e================================"
        };
        /** server start date, format yyyy-MM-dd. If set, %days% is computed from it. */
        public String startDate = "";
        /** send message only on the player's first join of this session window (minutes), 0 = always */
        public int rejoinCooldownMinutes = 0;
    }

    public static class WhereIs {
        public boolean enabled = true;
        /** allow non-op players to query others via /whereis */
        public boolean allowPublicQuery = false;
        /** broadcast coordinates to everyone when /whereis is used */
        public boolean broadcastOnQuery = true;
        /** seconds of the glowing (outline highlight) effect after /here and broadcast /whereis; 0 = disabled */
        public int highlightSeconds = 5;
    }

    public static ModConfig load() {
        ModConfig cfg;
        try {
            if (Files.exists(CONFIG_PATH)) {
                String json = new String(Files.readAllBytes(CONFIG_PATH), StandardCharsets.UTF_8);
                cfg = GSON.fromJson(json, ModConfig.class);
                if (cfg == null) cfg = new ModConfig();
                // Fill in any null sub-objects from older/partial configs
                if (cfg.backup == null) cfg.backup = new Backup();
                if (cfg.motd == null) cfg.motd = new Motd();
                if (cfg.whereis == null) cfg.whereis = new WhereIs();
            } else {
                cfg = new ModConfig();
            }
            // Auto-record the first launch date so %days% is never stuck at 0.
            if (cfg.motd == null) cfg.motd = new Motd();
            if (cfg.motd.startDate == null || cfg.motd.startDate.isBlank()) {
                cfg.motd.startDate = LocalDate.now().toString();
                save(cfg);
                McdrTools.LOGGER.info("[MCDRTools] 已记录开服日期: {}", cfg.motd.startDate);
            }
        } catch (Exception e) {
            McdrTools.LOGGER.error("[MCDRTools] 读取配置失败，使用默认配置: {}", e.getMessage());
            cfg = new ModConfig();
            cfg.motd.startDate = LocalDate.now().toString();
        }
        return cfg;
    }

    public static void save(ModConfig cfg) {
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Files.writeString(CONFIG_PATH, GSON.toJson(cfg), StandardCharsets.UTF_8);
        } catch (IOException e) {
            McdrTools.LOGGER.error("[MCDRTools] 保存配置失败: {}", e.getMessage());
        }
    }

    public void reload() {
        ModConfig loaded = load();
        this.backup = loaded.backup;
        this.motd = loaded.motd;
        this.whereis = loaded.whereis;
    }
}
