package ccsuite.cgwebproxy.widget;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.MenuItem;
import java.awt.PopupMenu;
import java.awt.RenderingHints;
import java.awt.SystemTray;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** The tray icon: double-click shows or hides the card, the menu lists every account with its images left, refresh, quit. */
final class Tray {
    final TrayIcon icon;
    final PopupMenu menu = new PopupMenu();
    final Runnable toggle, refresh, quit;

    Tray(Runnable toggle, Runnable refresh, Runnable quit) throws Exception {
        this.toggle = toggle; this.refresh = refresh; this.quit = quit;
        System.setProperty("java.awt.headless", "false");
        icon = new TrayIcon(image(), "cgw", menu);
        icon.setImageAutoSize(true);
        icon.addActionListener(e -> toggle.run());
        fill(List.of());
        SystemTray.getSystemTray().add(icon);
    }

    /** Two bars on a dark ground: the same two things the card shows. Drawn, not shipped as a file. */
    static BufferedImage image() {
        var img = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        var g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x1D3238));
        g.fillRoundRect(0, 0, 32, 32, 8, 8);
        g.setColor(new Color(0x44FF44));
        g.fillRoundRect(5, 8, 17, 6, 3, 3);
        g.setColor(new Color(0x26C6DA));
        g.fillRoundRect(5, 18, 22, 6, 3, 3);
        g.dispose();
        return img;
    }

    void fill(List<Page> pages) {
        menu.removeAll();
        var show = new MenuItem("Show / hide the card");
        show.addActionListener(e -> toggle.run());
        menu.add(show);
        var again = new MenuItem("Refresh now");
        again.addActionListener(e -> refresh.run());
        menu.add(again);
        menu.addSeparator();
        var hhmm = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());
        for (var p : pages) {
            var line = p.error() != null ? p.code() + "  no read" : p.pool() ? "ALL  " + p.remaining() + " of " + p.cap() + " left" : p.code() + "  " + p.remaining() + " of " + p.cap() + "  resets " + hhmm.format(p.resetAt());
            var item = new MenuItem(line);
            item.setEnabled(false);
            menu.add(item);
        }
        menu.addSeparator();
        var exit = new MenuItem("Quit");
        exit.addActionListener(e -> quit.run());
        menu.add(exit);
    }

    void update(List<Page> pages) {
        fill(pages);
        var all = pages.stream().filter(Page::pool).findFirst().or(() -> pages.stream().findFirst());
        icon.setToolTip(all.map(p -> "cgw: " + p.remaining() + " of " + p.cap() + " images left today").orElse("cgw: no data"));
    }

    void remove() { SystemTray.getSystemTray().remove(icon); }

    static boolean supported() { return SystemTray.isSupported(); }

    static String stamp() { return Instant.now().toString(); }
}
