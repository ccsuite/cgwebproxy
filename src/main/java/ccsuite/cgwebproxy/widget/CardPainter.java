package ccsuite.cgwebproxy.widget;

import java.time.Instant;

import javafx.geometry.VPos;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;
import javafx.scene.text.FontWeight;
import javafx.scene.text.TextAlignment;

/**
 * The card, in the manner of the ccacc taskbar cards (strip on the left, same fonts and bar sizes) but shorter and in its own violet palette so it is never
 * taken for one of them. Two bars: the share of the daily image quota used (right: images left of the cap) and the share of the 24 hour window gone (right:
 * time left). Coordinates are for a 101 x 27 card; the caller scales.
 */
final class CardPainter {
    static final double W = 101, H = 27, BTN = 23, LABEL = 17, RIGHT = 31, ROW = 8, GAP = 2, BAR = 5;
    static final Font BOLD = Font.font("System", FontWeight.BOLD, 8), SMALL = Font.font("System", FontWeight.BOLD, 7);
    static final Color RED = Color.web("#FF8A80"), ORANGE = Color.web("#FFAA00"), GREEN = Color.web("#44FF44"), GRAY = Color.web("#B0A8C8"),
        BG = Color.web("#2B2350"), BTN_BG = Color.web("#3C3278"), BTN_HOT = Color.web("#50449A"), TIME = Color.web("#B388FF");

    enum Hit { REFRESH, BACK, FORWARD }

    /** The strip: its upper half re-reads the accounts, the lower left goes back a page, the lower right forward. */
    static Hit hit(double x, double y) {
        if (y < H * 0.5) return Hit.REFRESH;
        return x < BTN / 2 ? Hit.BACK : Hit.FORWARD;
    }

    static Color use(double p) { return p >= 80 ? RED : p >= 60 ? ORANGE : GREEN; }

    static String pct(double v) { return "%d%%".formatted(Math.round(v)); }

    static void draw(GraphicsContext g, Page p, int cur, int count, boolean hot, Instant now) {
        g.setTextBaseline(VPos.CENTER);
        g.setFill(BG);
        g.fillRect(0, 0, W, H);
        strip(g, p, cur, count, hot);
        if (p == null || p.error() != null) { message(g, p == null ? "no data" : "no read"); return; }
        var x0 = BTN + 3;
        var top = (H - (2 * ROW + GAP)) / 2;
        var used = p.usedPct();
        var left = p.remaining() + "/" + p.cap();
        row(g, x0, top, used, use(used), use(used), left.length() > 5 ? String.valueOf(p.remaining()) : left, p.remaining() == 0 ? RED : Color.WHITE);
        row(g, x0, top + ROW + GAP, p.elapsedPct(now), Color.WHITE, TIME, p.left(now), Color.WHITE);
    }

    /** The code of the account (or ALL) over its page number; the fill brightens under the mouse. */
    static void strip(GraphicsContext g, Page p, int cur, int count, boolean hot) {
        g.setFill(hot ? BTN_HOT : BTN_BG);
        g.fillRect(0, 0, BTN, H);
        g.setTextAlign(TextAlignment.CENTER);
        g.setFont(BOLD);
        g.setFill(p != null && p.error() != null ? RED : Color.WHITE);
        var id = p == null ? "?" : p.code();
        g.fillText((id.length() > 3 ? id.substring(0, 3) : id).toUpperCase(), BTN / 2, H * 0.30);
        g.setFont(SMALL);
        g.setFill(GRAY);
        g.fillText((cur + 1) + "/" + Math.max(count, 1), BTN / 2, H * 0.74);
    }

    static void row(GraphicsContext g, double x0, double y, double p, Color pc, Color bc, String right, Color rc) {
        var cy = y + ROW / 2;
        g.setFont(BOLD);
        g.setTextAlign(TextAlignment.RIGHT);
        g.setFill(pc);
        g.fillText(pct(p), x0 + LABEL, cy);
        var bx = x0 + LABEL + 1;
        var bw = W - bx - RIGHT - 2;
        g.setFill(bc);
        g.fillRect(bx, cy - BAR / 2, bw * Page.clamp(p) / 100, BAR);
        g.setTextAlign(TextAlignment.LEFT);
        g.setFill(rc);
        g.fillText(right, Math.max(bx, W - RIGHT), cy);
    }

    static void message(GraphicsContext g, String text) {
        g.setFill(GRAY);
        g.setFont(BOLD);
        g.setTextAlign(TextAlignment.CENTER);
        g.fillText(text, (W + BTN) / 2, H / 2);
    }
}
