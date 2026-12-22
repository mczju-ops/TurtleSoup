package io.mczju.turtlesoup.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Small admin-toggleable runtime switches persisted in the plugin data folder.
 *
 * <p>Not a Bukkit {@code config.yml}: the only switch is changed through the
 * permission-gated {@code /turtlesoup admin guess-assist <on|off>} command and
 * takes effect immediately, so no reload command is required.</p>
 */
public final class GameSettingsStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path file;
    private final Plugin owner;
    private volatile boolean guessAssist;

    public GameSettingsStore(Plugin plugin) {
        this.owner = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("settings.json");
        this.guessAssist = load();
    }

    /** When true: 5-second guess cooldown, closing guess UI, ActionBar-only result. */
    public boolean guessAssistEnabled() {
        return guessAssist;
    }

    public boolean setGuessAssistEnabled(boolean enabled) {
        if (guessAssist == enabled) return true;
        if (!persist(enabled)) return false;
        guessAssist = enabled;
        return true;
    }

    private boolean load() {
        if (!Files.isRegularFile(file)) return true;
        try {
            Stored stored = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Stored.class);
            if (stored == null || stored.guessAssist == null) {
                owner.getLogger().warning("设置文件缺少字段，使用默认值: " + file);
                return true;
            }
            return stored.guessAssist;
        } catch (IOException | JsonParseException ex) {
            owner.getLogger().warning("设置文件读取失败，使用默认值: " + ex.getMessage());
            return true;
        }
    }

    private boolean persist(boolean enabled) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(new Stored(enabled)), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            owner.getLogger().warning("设置文件保存失败: " + ex.getMessage());
            return false;
        }
    }

    private static final class Stored {
        private Boolean guessAssist;

        Stored(Boolean guessAssist) {
            this.guessAssist = guessAssist;
        }
    }
}
