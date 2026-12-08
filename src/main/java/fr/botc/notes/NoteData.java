package fr.botc.notes;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

/** Position/taille (globales, config/botc-notes.json) + onglets (par monde, config/botc-notes/). */
public class NoteData {
    public static final int BORDER = 12;
    /** Bord gauche réduit : le texte commence presque contre le cadre. */
    public static final int LEFT = 1;
    /** Largeur de la bande de déplacement à gauche. */
    public static final int LEFT_GRAB = 4;
    public static final int TAB_H = 14;
    public static final int MIN_W = 90;
    public static final int MIN_H = 50;
    public static final int MAX_TABS = 40;
    public static final int MAX_NAME = 16;
    /** Nom enregistré d'un onglet sans titre (affiché traduit via NoteRenderer.label). */
    public static final String DEFAULT_NAME = "Untitled";

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("botc-notes.json");
    private static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("botc-notes");
    private static NoteData instance;

    public static class Tab {
        public String name = DEFAULT_NAME;
        public String text = "";
    }

    public static class WorldNotes {
        public List<Tab> tabs;
        public int page;
    }

    // Réglages globaux
    public boolean visible = true;
    /** true = maintenir la touche pour garder la souris libre, false = appui pour basculer. */
    public boolean cursorHold = false;
    public int x = 8;
    public int y = 40;
    public int w = 170;
    public int h = 110;

    // Notes du monde courant
    public List<Tab> tabs = new ArrayList<>();
    public int page = 0;

    // Anciens formats (migration uniquement)
    public String text = "";
    public String[] pages;

    /** Décalage horizontal (px) de la barre d'onglets quand il y en a beaucoup. */
    public transient int tabScroll = 0;

    private transient String worldKey;
    private transient boolean legacyPending;

    public static NoteData get() {
        if (instance == null) instance = load();
        return instance;
    }

    private static NoteData load() {
        try {
            if (Files.exists(FILE)) {
                NoteData d = GSON.fromJson(Files.readString(FILE, StandardCharsets.UTF_8), NoteData.class);
                if (d != null) {
                    d.normalize();
                    d.legacyPending = true;
                    return d;
                }
            }
        } catch (Exception e) {
            BotcNotes.LOGGER.warn("Lecture de botc-notes.json impossible, bloc-notes vide", e);
            backup(FILE);
        }
        NoteData n = new NoteData();
        n.normalize();
        return n;
    }

    // ---------- Fichiers ----------

    /** Écrit dans un fichier temporaire puis le déplace : pas de fichier à moitié écrit en cas de crash. */
    private static void writeAtomic(Path target, String content) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tmp, content, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Garde une copie « .bak » d'un fichier illisible avant qu'il soit écrasé. */
    private static void backup(Path f) {
        try {
            if (Files.exists(f)) {
                Files.copy(f, f.resolveSibling(f.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
            // pas grave : la copie est un filet de sécurité
        }
    }

    // ---------- Onglets ----------

    public Tab currentTab() {
        return tabs.get(page);
    }

    public String current() {
        return currentTab().text;
    }

    public void setCurrent(String s) {
        currentTab().text = s;
    }

    private void normalize() {
        if (tabs == null) tabs = new ArrayList<>();
        if (tabs.isEmpty()) {
            if (pages != null) {
                for (int i = 0; i < pages.length; i++) {
                    if (pages[i] != null && !pages[i].isEmpty()) {
                        Tab t = new Tab();
                        t.name = "Page " + (i + 1);
                        t.text = pages[i];
                        tabs.add(t);
                    }
                }
            }
            if (tabs.isEmpty()) {
                Tab t = new Tab();
                if (text != null) t.text = text;
                tabs.add(t);
            }
        }
        for (Tab t : tabs) {
            if (t.name == null || t.name.isBlank()) t.name = DEFAULT_NAME;
            if (t.text == null) t.text = "";
        }
        pages = null;
        text = "";
        page = Math.max(0, Math.min(page, tabs.size() - 1));
    }

    // ---------- Par monde ----------

    /** Appelé à l'entrée dans un monde : charge les notes de ce monde. */
    public void enterWorld(String key) {
        leaveWorld();
        worldKey = key;
        WorldNotes w = null;
        Path f = DIR.resolve(key + ".json");
        try {
            if (Files.exists(f)) {
                w = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), WorldNotes.class);
            }
        } catch (Exception e) {
            BotcNotes.LOGGER.warn("Lecture des notes du monde impossible", e);
            backup(f);
        }
        if (w != null && w.tabs != null && !w.tabs.isEmpty()) {
            tabs = w.tabs;
            page = w.page;
        } else if (!legacyPending) {
            tabs = new ArrayList<>();
            tabs.add(new Tab());
            page = 0;
        }
        // si legacyPending : les anciennes notes sont reprises par le premier monde ouvert
        legacyPending = false;
        normalize();
        saveWorld();
    }

    /** Appelé à la sortie d'un monde. */
    public void leaveWorld() {
        if (worldKey != null) saveWorld();
        worldKey = null;
    }

    private void saveWorld() {
        if (worldKey == null) return;
        try {
            Files.createDirectories(DIR);
            WorldNotes w = new WorldNotes();
            w.tabs = tabs;
            w.page = page;
            writeAtomic(DIR.resolve(worldKey + ".json"), GSON.toJson(w));
        } catch (IOException e) {
            BotcNotes.LOGGER.warn("Enregistrement des notes du monde impossible", e);
        }
    }

    public void save() {
        try {
            JsonObject o = GSON.toJsonTree(this).getAsJsonObject();
            o.remove("tabs");
            o.remove("page");
            o.remove("pages");
            o.remove("text");
            writeAtomic(FILE, GSON.toJson(o));
        } catch (IOException e) {
            BotcNotes.LOGGER.warn("Enregistrement de botc-notes.json impossible", e);
        }
        saveWorld();
    }

    /** Garde la note entièrement visible quelle que soit la taille de la fenêtre. */
    public void clamp(int screenW, int screenH) {
        w = Math.max(MIN_W, Math.min(w, screenW));
        h = Math.max(MIN_H, Math.min(h, screenH));
        x = Math.max(0, Math.min(x, screenW - w));
        y = Math.max(0, Math.min(y, screenH - h));
    }
}