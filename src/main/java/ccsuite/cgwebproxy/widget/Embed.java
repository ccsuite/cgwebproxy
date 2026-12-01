package ccsuite.cgwebproxy.widget;

import ccsuite.taskbarslot.Cards;
import ccsuite.taskbarslot.Relayout;
import ccsuite.taskbarslot.Slot;
import ccsuite.taskbarslot.SlotInstaller;
import ccsuite.taskbarslot.SlotState;

/**
 * The card as one slot of the shared taskbar band (module taskbarslot): the slot DLL is installed for this user, the card is registered (id, window title,
 * order) so the band is one card longer the next time Explorer creates it, and every second the slot is asked to embed the window of that title. While the
 * band cannot hold it yet the card keeps floating, so it is never invisible.
 */
final class Embed {
    static final String ID = "cgw", TITLE = "cgw-taskbar-card";
    static final int ORDER = 10;

    final Cards cards = Cards.live();
    Slot slot;

    void start() throws Exception {
        Diag.log("slot DLL " + SlotInstaller.install() + ", card registered as " + ID + " order " + ORDER);
        cards.register(ID, TITLE, ORDER);
        slot = Slot.registered(cards, ID, TITLE);
        try { Relayout.send(); } catch (RuntimeException | LinkageError notLoadedYet) { /* an older band answers nothing: Explorer reads the cards when it next creates the band */ }
    }

    boolean embedded() { return slot != null && slot.embedded; }

    SlotState tick() { return slot.tick(); }

    /** Leaves the band and un-registers the card. */
    void stop() {
        if (slot != null) slot.release();
        cards.unregister(ID);
    }
}
