package ccsuite.cgwebproxy.widget;

import java.util.function.Consumer;
import javafx.scene.canvas.Canvas;
import ccsuite.taskbarslot.Cards;
import ccsuite.taskbarslot.Relayout;
import ccsuite.taskbarslot.Slot;
import ccsuite.taskbarslot.SlotInstaller;
import ccsuite.taskbarslot.SlotState;
import ccsuite.taskbarslot.tray.FxTrayCard;
import ccsuite.taskbarslot.tray.TrayCard;
import ccsuite.taskbarslot.tray.TrayEvent;

/**
 * The card in the taskbar. On the Windows 11 taskbar it is a card window of its own in a strip the taskbar gives up at its far end (module taskbarslot, {@link FxTrayCard}): no
 * DLL, no registration, it takes room only while cgw runs and needs no other tool. On a Windows 10 / ExplorerPatcher taskbar it is one slot of the shared band:
 * the slot DLL is installed for this user, the card is registered (id, window title, order) so the band is one card longer the next time Explorer creates it,
 * and every second the slot is asked to embed the window of that title; while the band cannot hold it yet the card keeps floating.
 */
final class Embed {
    static final String ID = "cgw", TITLE = "cgw-taskbar-card";
    static final int ORDER = 10;

    final Cards cards = Cards.live();
    final FxTrayCard tray;
    Slot slot;

    Embed(Canvas canvas, Runnable paint, Consumer<TrayEvent> input) { tray = new FxTrayCard(TITLE, ORDER, (int) CardPainter.W, (int) CardPainter.H, canvas, paint, input); }

    void start() throws Exception {
        if (TrayCard.route()) { Diag.log("taskbar strip: the card is a window of its own in a strip the taskbar gives up (Windows 11 or Windows 10 taskbar)"); return; }
        band();
    }

    void band() throws Exception {
        if (slot != null) return;
        Diag.log("slot DLL " + SlotInstaller.install() + ", card registered as " + ID + " order " + ORDER);
        cards.register(ID, TITLE, ORDER, (int) CardPainter.W, (int) CardPainter.H);
        slot = Slot.registered(cards, ID, TITLE);
        try { Relayout.send(); } catch (RuntimeException | LinkageError notLoadedYet) { /* an older band answers nothing: Explorer reads the cards when it next creates the band */ }
    }

    boolean onTray() { return tray.embedded() || TrayCard.route(); }

    boolean embedded() { return tray.embedded() || slot != null && slot.embedded; }

    SlotState tick() {
        if (onTray()) { if (slot != null) slot.release(); return tray.tick(); }
        tray.release();
        try { band(); } catch (Exception e) { Diag.log("slot: " + e.getMessage()); return SlotState.WAITING; }
        return slot.tick();
    }

    /** Pushes the card's picture after a redraw (on the Windows 11 taskbar; in the band the window draws itself). */
    void show() { tray.show(); }

    /** Leaves the taskbar; on the band route the card is also un-registered. */
    void stop() {
        tray.release();
        if (slot != null) { slot.release(); cards.unregister(ID); }
    }
}
