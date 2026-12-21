package io.mczju.turtlesoup.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.bukkit.inventory.meta.BookMeta;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Admin-uploaded signed-book rule content. Never modifies the official knowledge snapshot. */
public final class RuleBookStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    public static final int MAX_PAGES = 100;

    private final Path file;
    private final Plugin loggerOwner;
    private volatile RuleBook current;

    public RuleBookStore(Plugin plugin) {
        this.loggerOwner = plugin;
        this.file = plugin.getDataFolder().toPath().resolve("rulebook.json");
        this.current = load();
    }

    public Optional<RuleBook> current() {
        return Optional.ofNullable(current);
    }

    public boolean upload(BookMeta meta) {
        if (meta == null) return false;
        String title = meta.hasTitle() ? meta.getTitle() : null;
        String author = meta.hasAuthor() ? meta.getAuthor() : null;
        List<String> pages = meta.getPages();
        if (title == null || title.isBlank() || author == null || author.isBlank()
                || pages == null || pages.isEmpty() || pages.size() > MAX_PAGES) return false;
        List<String> clean = new ArrayList<>();
        for (String page : pages) {
            if (page == null || page.isBlank()) return false;
            clean.add(page);
        }
        RuleBook next = new RuleBook(title.trim(), author.trim(), List.copyOf(clean));
        if (!persist(next)) return false;
        current = next;
        return true;
    }

    public boolean clear() {
        if (current == null) return true;
        RuleBook old = current;
        current = null;
        try {
            Files.deleteIfExists(file);
            return true;
        } catch (IOException ex) {
            current = old;
            loggerOwner.getLogger().warning("清除规则书失败: " + ex.getMessage());
            return false;
        }
    }

    private RuleBook load() {
        if (!Files.isRegularFile(file)) return null;
        try {
            RuleBook book = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), RuleBook.class);
            if (book == null || book.title() == null || book.title().isBlank()
                    || book.author() == null || book.author().isBlank()
                    || book.pages() == null || book.pages().isEmpty() || book.pages().size() > MAX_PAGES
                    || book.pages().stream().anyMatch(p -> p == null || p.isBlank())) {
                loggerOwner.getLogger().warning("规则书文件无效，忽略: " + file);
                return null;
            }
            return book;
        } catch (IOException | JsonParseException ex) {
            loggerOwner.getLogger().warning("规则书读取失败，忽略: " + ex.getMessage());
            return null;
        }
    }

    private boolean persist(RuleBook book) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temp = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temp, GSON.toJson(book), StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException ex) {
            loggerOwner.getLogger().warning("规则书保存失败: " + ex.getMessage());
            return false;
        }
    }

    public record RuleBook(String title, String author, List<String> pages) {
        public RuleBook {
            title = title == null ? "" : title;
            author = author == null ? "" : author;
            pages = pages == null ? List.of() : List.copyOf(pages);
        }
    }
}
