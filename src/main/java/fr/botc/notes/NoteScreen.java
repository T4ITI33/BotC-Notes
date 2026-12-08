package fr.botc.notes;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Écran transparent d'édition : le jeu continue, la souris est libre.
 * Se ferme avec Échap, la touche d'ouverture (hors écriture) ou un clic à côté de la note.
 */
public class NoteScreen extends Screen {
    private static final int HANDLE_SIZE = 12;
    /** Sauvegarde automatique du texte tapé : 100 ticks = 5 secondes. */
    private static final int AUTOSAVE_TICKS = 100;

    private NoteEditor editor;
    private boolean dragging;
    private boolean resizing;
    private double grabX, grabY;
    private int startW, startH;

    private boolean renaming;
    private TextFieldWidget renameField;
    private int confirmDelete = -1;
    private long lastClickTime;
    private int lastClickTab = -1;

    private boolean dirty;
    private int saveTimer;

    public NoteScreen() {
        super(Text.translatable("botc-notes.title"));
    }

    private NoteData data() {
        return NoteData.get();
    }

    // ---------- Éditeur ----------

    private NoteEditor createEditor() {
        NoteData d = data();
        NoteEditor e = new NoteEditor(textRenderer,
                d.x + NoteData.LEFT, d.y + NoteData.TAB_H + 2,
                d.w - NoteData.LEFT - NoteData.BORDER, d.h - NoteData.TAB_H - 2 - NoteData.BORDER,
                NoteRenderer.placeholder(), Text.translatable("botc-notes.title"));
        e.setText(d.current());
        e.setChangeListener(s -> {
            d.setCurrent(s);
            dirty = true;
        });
        return e;
    }

    @Override
    protected void init() {
        data().clamp(width, height);
        boolean wasFocused = editor != null && editor.isFocused();
        editor = createEditor();
        addDrawableChild(editor);
        if (wasFocused) setFocused(editor);
    }

    private void relayout() {
        boolean focused = editor.isFocused();
        remove(editor);
        editor = createEditor();
        addDrawableChild(editor);
        if (focused) setFocused(editor);
    }

    /** Mode « maintenir » : on ferme dès que la touche est relâchée, sauf pendant l'écriture,
     *  le renommage ou un déplacement/redimensionnement en cours. */
    @Override
    public void tick() {
        super.tick();

        // sauvegarde automatique : le texte tapé n'est plus perdu en cas de plantage
        if (dirty && ++saveTimer >= AUTOSAVE_TICKS) {
            data().save();
            dirty = false;
            saveTimer = 0;
        }

        if (!data().cursorHold || renaming || dragging || resizing) return;
        if (editor != null && editor.isFocused()) return;
        if (!BotcNotes.isCursorKeyDown(client)) close();
    }

    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) {
        // pas de flou ni d'assombrissement
    }

    // ---------- Rendu ----------

    @Override
    public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
        NoteData d = data();
        NoteRenderer.drawFrame(ctx, textRenderer, d);
        super.render(ctx, mouseX, mouseY, delta);
        NoteRenderer.drawHandle(ctx, d);
        NoteRenderer.drawTabs(ctx, textRenderer, d, true, mouseX, mouseY, confirmDelete);

        // champ de renommage dessiné par-dessus l'onglet
        if (renaming && renameField != null) {
            int tx = NoteRenderer.tabX(textRenderer, d, d.page);
            int tw = Math.max(NoteRenderer.tabWidths(textRenderer, d)[d.page], 50);
            // fond + trait doré, comme avant
            ctx.fill(tx, d.y + 1, tx + tw, d.y + NoteData.TAB_H, 0xFF202020);
            ctx.fill(tx, d.y + NoteData.TAB_H - 1, tx + tw, d.y + NoteData.TAB_H, NoteRenderer.ACCENT);
            // le champ n'affiche que le texte, aligné sur celui des onglets
            renameField.setX(tx + 3);
            renameField.setY(d.y + 3);
            renameField.setWidth(tw - 6);
            renameField.setHeight(9);
            renameField.render(ctx, mouseX, mouseY, delta);
        }
    }

    // ---------- Zones ----------

    private boolean inHandle(double mx, double my) {
        NoteData d = data();
        return mx >= d.x + d.w - HANDLE_SIZE && mx < d.x + d.w && my >= d.y + d.h - HANDLE_SIZE && my < d.y + d.h;
    }

    private boolean inNote(double mx, double my) {
        NoteData d = data();
        return mx >= d.x && mx < d.x + d.w && my >= d.y && my < d.y + d.h;
    }

    /** Zone de déplacement : barre d'onglets (partie libre) + bords. */
    private boolean inBorder(double mx, double my) {
        NoteData d = data();
        if (!inNote(mx, my)) return false;
        int b = NoteData.BORDER;
        return my < d.y + NoteData.TAB_H || mx < d.x + NoteData.LEFT_GRAB || mx >= d.x + d.w - b || my >= d.y + d.h - b;
    }

    // ---------- Onglets ----------

    private void switchTo(int i) {
        NoteData d = data();
        if (i < 0 || i >= d.tabs.size() || i == d.page) return;
        d.page = i;
        NoteRenderer.ensureVisible(textRenderer, d);
        relayout();
        d.save();
        dirty = false;
    }

    /** blank = true : champ vide (nouvel onglet), on écrit directement sans effacer le nom par défaut. */
    private void startRename(boolean blank) {
        NoteData d = data();
        NoteRenderer.ensureVisible(textRenderer, d);
        renaming = true;

        String current = d.currentTab().name;
        boolean isDefault = NoteData.DEFAULT_NAME.equals(current);

        renameField = new TextFieldWidget(textRenderer, 0, 0, 80, NoteData.TAB_H - 1, Text.empty());
        renameField.setMaxLength(NoteData.MAX_NAME);
        renameField.setDrawsBackground(false);
        renameField.setEditable(true);
        renameField.setText(blank || isDefault ? "" : current);

        // le champ du titre prend la main : l'éditeur de texte n'a plus le focus
        setFocused(null);
        editor.setFocused(false);
        renameField.setFocused(true);
    }

    private void endRename() {
        renaming = false;
        renameField = null;
    }

    private void commitRename() {
        String s = renameField != null ? renameField.getText().trim() : "";
        data().currentTab().name = s.isEmpty() ? NoteData.DEFAULT_NAME : s;
        endRename();
        NoteRenderer.ensureVisible(textRenderer, data());
        data().save();
        dirty = false;
    }

    private void deleteTab(int i) {
        NoteData d = data();
        if (d.tabs.size() <= 1) return;
        d.tabs.remove(i);
        if (d.page > i || d.page >= d.tabs.size()) d.page = Math.max(0, d.page - 1);
        NoteRenderer.ensureVisible(textRenderer, d);
        relayout();
        d.save();
        dirty = false;
    }

    // ---------- Souris ----------

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        NoteData d = data();
        if (renaming) {
            // clic dans le champ : on laisse le champ gérer (curseur, sélection)
            if (renameField != null && renameField.isMouseOver(mx, my)) {
                return renameField.mouseClicked(mx, my, button);
            }
            commitRename();
            return true;
        }

        int tab = NoteRenderer.tabAt(textRenderer, d, mx, my);
        if (tab == NoteRenderer.PLUS) {
            confirmDelete = -1;
            if (button == 0 && d.tabs.size() < NoteData.MAX_TABS) {
                d.tabs.add(new NoteData.Tab());
                d.page = d.tabs.size() - 1;
                relayout();
                startRename(true);
            }
            return true;
        }
        if (tab >= 0) {
            if (button == 0) {
                if (NoteRenderer.inClose(textRenderer, d, tab, mx)) {
                    if (confirmDelete == tab || d.tabs.get(tab).text.isEmpty()) {
                        confirmDelete = -1;
                        deleteTab(tab);
                    } else {
                        confirmDelete = tab;
                    }
                    return true;
                }
                confirmDelete = -1;
                long now = System.currentTimeMillis();
                boolean dbl = tab == lastClickTab && now - lastClickTime < 350;
                lastClickTime = now;
                lastClickTab = tab;
                switchTo(tab);
                if (dbl) startRename(false);
            } else if (button == 1) {
                confirmDelete = -1;
                switchTo(tab);
                startRename(false);
            }
            return true;
        }
        confirmDelete = -1;

        if (button == 0 && inHandle(mx, my)) {
            resizing = true;
            grabX = mx;
            grabY = my;
            startW = d.w;
            startH = d.h;
            return true;
        }
        if (button == 0 && inBorder(mx, my)) {
            dragging = true;
            grabX = mx - d.x;
            grabY = my - d.y;
            return true;
        }
        if (inNote(mx, my)) {
            return super.mouseClicked(mx, my, button);
        }
        close();
        return true;
    }

    @Override
    public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        NoteData d = data();
        if (renaming && renameField != null) {
            return renameField.mouseDragged(mx, my, button, dx, dy);
        }
        if (dragging) {
            d.x = (int) Math.round(mx - grabX);
            d.y = (int) Math.round(my - grabY);
            d.clamp(width, height);
            editor.setX(d.x + NoteData.LEFT);
            editor.setY(d.y + NoteData.TAB_H + 2);
            return true;
        }
        if (resizing) {
            d.w = (int) Math.round(startW + (mx - grabX));
            d.h = (int) Math.round(startH + (my - grabY));
            d.w = Math.max(NoteData.MIN_W, Math.min(d.w, width - d.x));
            d.h = Math.max(NoteData.MIN_H, Math.min(d.h, height - d.y));
            relayout();
            return true;
        }
        return super.mouseDragged(mx, my, button, dx, dy);
    }

    /** Molette sur la barre d'onglets : fait défiler les onglets. */
    @Override
    public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        NoteData d = data();
        if (mx >= d.x && mx < d.x + d.w && my >= d.y && my < d.y + NoteData.TAB_H) {
            double amount = vertical != 0 ? vertical : horizontal;
            d.tabScroll -= (int) Math.round(amount * 24);
            NoteRenderer.clampScroll(textRenderer, d);
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        if (renaming && renameField != null) {
            return renameField.mouseReleased(mx, my, button);
        }
        if (dragging || resizing) {
            dragging = false;
            resizing = false;
            data().save();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    // ---------- Clavier ----------

    @Override
    public boolean charTyped(char chr, int modifiers) {
        if (renaming && renameField != null) {
            renameField.setFocused(true);
            renameField.charTyped(chr, modifiers);
            return true;
        }
        return super.charTyped(chr, modifiers);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (renaming && renameField != null) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                commitRename();
            } else if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                endRename();
            } else {
                renameField.setFocused(true);
                renameField.keyPressed(keyCode, scanCode, modifiers);
            }
            return true;
        }

        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            close();
            return true;
        }
        if (BotcNotes.cursorKey.matchesKey(keyCode, scanCode) && !data().cursorHold
                && !(editor != null && editor.isFocused())) {
            close();
            return true;
        }

        int n = Math.min(9, data().tabs.size());
        if (hasControlDown() && keyCode >= GLFW.GLFW_KEY_1 && keyCode < GLFW.GLFW_KEY_1 + n) {
            switchTo(keyCode - GLFW.GLFW_KEY_1);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public void removed() {
        data().save();
        dirty = false;
        super.removed();
    }
}