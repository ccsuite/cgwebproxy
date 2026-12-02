package ccsuite.cgwebproxy.widget;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import ccsuite.taskbarslot.SlotState;
import ccsuite.taskbarslot.tray.TrayEvent;

import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Rectangle2D;
import javafx.scene.Group;
import javafx.scene.Scene;
import javafx.scene.canvas.Canvas;
import javafx.scene.image.WritableImage;
import javafx.stage.Screen;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/**
 * The card: one page per account and ALL first. Floating (always on top, draggable, no taskbar button) or, with --taskbar, a slot of the shared taskbar band that
 * draws into whatever size the band gives it. Keys: Left/Right page, R refresh, + and - resize (floating), Esc hide. Nothing polls on the FX side: a daemon
 * thread reads the accounts and asks for one redraw; no endless Timeline.
 */
public class CardApp extends Application {
    public static String curl = "chrome152", shot;
    public static boolean demo, taskbar;
    public static int every = 300;
    /** 0 means: the size remembered from last time, else 1.0 (JavaFX already applies the display scaling, so 1.0 is the size of the ccacc taskbar cards). */
    public static double scale = 0;

    final Canvas canvas = new Canvas();
    final ObjectMapper json = new ObjectMapper();
    final Path state = Path.of(System.getProperty("user.home"), "ccsuite", "cgwebproxy", "widget.json");
    volatile List<Page> pages = List.of();
    Group root;
    Stage stage;
    Tray tray;
    Embed embed;
    ScheduledExecutorService timer;
    int cur;
    boolean hot, moved;
    double dragX, dragY, drawScale = 1, offX, offY;

    /** The entry the CLI calls (a separate class from the Application, as a shaded jar needs). A second launch shows the first card and returns. */
    public static int run(boolean demo, String shot, int every, double scale, String curl, boolean taskbar) {
        System.setProperty("java.awt.headless", "false");
        if (shot == null && !demo && !Single.claim()) { System.err.println("cgw widget is already running: asked it to show its card"); return 0; }
        CardApp.demo = demo;
        CardApp.shot = shot;
        CardApp.every = every;
        CardApp.scale = scale;
        CardApp.curl = curl;
        CardApp.taskbar = taskbar && shot == null && !demo;
        Application.launch(CardApp.class);
        return 0;
    }

    @Override public void start(Stage owner) throws Exception {
        Platform.setImplicitExit(false);
        if (shot == null) Diag.start(taskbar ? "taskbar" : "floating");
        var saved = saved();
        if (scale <= 0) scale = saved.path("scale").asDouble(1.0);
        canvas.setWidth(CardPainter.W * scale);
        canvas.setHeight(CardPainter.H * scale);
        root = new Group(canvas);
        if (taskbar) { embed = new Embed(canvas, this::paint, this::input); embed.start(); stage = newStage(null); }
        else {
            owner.initStyle(StageStyle.UTILITY);
            owner.setOpacity(0);
            owner.setX(-10000);
            owner.show();
            stage = newStage(owner);
        }
        place(saved);
        Single.onShow = () -> Platform.runLater(this::show);
        timer = Executors.newSingleThreadScheduledExecutor(r -> Thread.ofPlatform().daemon().name("cgw-feed").unstarted(r));
        if (shot == null && Tray.supported()) tray = new Tray(this::toggle, this::refresh, this::quit);
        timer.scheduleWithFixedDelay(this::read, 0, shot == null ? every : 3600, TimeUnit.SECONDS);
        timer.scheduleWithFixedDelay(this::beat, 30, 30, TimeUnit.SECONDS);
        if (taskbar) timer.scheduleWithFixedDelay(() -> Platform.runLater(this::tick), 1, 1, TimeUnit.SECONDS);
        if (shot == null && !(embed != null && embed.onTray())) stage.show();
    }

    /** The card window. In the taskbar the title is the one the slot looks for, there is no owner and no always-on-top (the window becomes a child of the band). */
    Stage newStage(Stage owner) {
        var s = new Stage(StageStyle.UNDECORATED);
        if (owner != null) s.initOwner(owner);
        s.setAlwaysOnTop(!taskbar);
        s.setTitle(taskbar ? Embed.TITLE : "cgw");
        var scene = new Scene(root, canvas.getWidth(), canvas.getHeight());
        scene.widthProperty().addListener((o, a, w) -> { canvas.setWidth(w.doubleValue()); draw(); });
        scene.heightProperty().addListener((o, a, h) -> { canvas.setHeight(h.doubleValue()); draw(); });
        wire(scene);
        s.setScene(scene);
        return s;
    }

    /** Once a second in the taskbar: embed when the band is long enough; when Explorer restarted the window died with the band, so make a new one. */
    void tick() {
        var t0 = System.nanoTime();
        var state = embed.tick();
        Diag.slot(state, t0);
        if (embed.onTray()) { if (stage.isShowing()) stage.hide(); return; }
        if (state != SlotState.LOST) return;
        Diag.log("the band is gone (Explorer restarted?): making a new card window");
        stage.getScene().setRoot(new Group());
        stage.close();
        root = new Group(canvas);
        stage = newStage(null);
        place(saved());
        stage.show();
    }

    boolean embedded() { return embed != null && embed.embedded(); }

    double ux(double x) { return (x - offX) / drawScale; }

    double uy(double y) { return (y - offY) / drawScale; }

    void wire(Scene scene) {
        scene.setOnMouseMoved(e -> { var h = ux(e.getX()) < CardPainter.BTN; if (h != hot) { hot = h; draw(); } });
        scene.setOnMouseExited(e -> { hot = false; draw(); });
        scene.setOnMousePressed(e -> {
            moved = false;
            dragX = e.getScreenX() - stage.getX();
            dragY = e.getScreenY() - stage.getY();
            if (ux(e.getX()) >= CardPainter.BTN) return;
            switch (CardPainter.hit(ux(e.getX()), uy(e.getY()))) {
                case REFRESH -> refresh();
                case BACK -> page(-1);
                case FORWARD -> page(1);
            }
        });
        scene.setOnMouseDragged(e -> { if (!embedded() && (ux(e.getX()) >= CardPainter.BTN || moved)) { moved = true; stage.setX(e.getScreenX() - dragX); stage.setY(e.getScreenY() - dragY); } });
        scene.setOnMouseReleased(e -> { if (moved) { keepInside(); save(); } });
        scene.setOnScroll(e -> { if (e.getDeltaY() != 0) page(e.getDeltaY() < 0 ? 1 : -1); });
        scene.setOnKeyPressed(e -> {
            switch (e.getCode()) {
                case LEFT -> page(-1);
                case RIGHT -> page(1);
                case R -> refresh();
                case PLUS, EQUALS, ADD -> resize(1.15);
                case MINUS, SUBTRACT -> resize(1 / 1.15);
                case ESCAPE -> { if (!embedded()) stage.hide(); }
                default -> { }
            }
        });
    }

    JsonNode saved() {
        try { return json.readTree(Files.readString(state)); } catch (Exception none) { return json.createObjectNode(); }
    }

    /** Where it was left, if that spot is still on a screen; else the bottom right corner of the main screen. */
    void place(JsonNode s) {
        if (s.has("x")) { stage.setX(s.path("x").asDouble()); stage.setY(s.path("y").asDouble()); }
        else {
            Rectangle2D b = Screen.getPrimary().getVisualBounds();
            stage.setX(b.getMaxX() - canvas.getWidth() - 12);
            stage.setY(b.getMaxY() - canvas.getHeight() - 12);
        }
        keepInside();
    }

    /** Never under the taskbar or off the screen: the card stays inside the usable area of the screen it is on (the taskbar would cover it). */
    void keepInside() {
        if (embedded()) return;
        Rectangle2D b = Screen.getScreensForRectangle(stage.getX(), stage.getY(), canvas.getWidth(), canvas.getHeight()).stream().findFirst().orElse(Screen.getPrimary()).getVisualBounds();
        stage.setX(Math.max(b.getMinX(), Math.min(stage.getX(), b.getMaxX() - canvas.getWidth())));
        stage.setY(Math.max(b.getMinY(), Math.min(stage.getY(), b.getMaxY() - canvas.getHeight())));
    }

    void save() {
        try {
            Files.createDirectories(state.getParent());
            Files.writeString(state, json.writeValueAsString(json.createObjectNode().put("x", stage.getX()).put("y", stage.getY()).put("scale", scale)));
        } catch (Exception e) { System.err.println("widget: " + e.getMessage()); }
    }

    /** + and - make the floating card bigger or smaller (the size is kept for next time); in the taskbar the band decides. */
    void resize(double factor) {
        if (embedded()) return;
        scale = Math.max(0.75, Math.min(4, scale * factor));
        canvas.setWidth(CardPainter.W * scale);
        canvas.setHeight(CardPainter.H * scale);
        stage.sizeToScene();
        keepInside();
        draw();
        save();
    }

    void read() {
        try {
            pages = demo ? Feed.demo() : new Feed(curl).read();
        } catch (Exception e) { System.err.println("widget read: " + e.getMessage()); Diag.log("read of the accounts failed: " + e.getMessage()); }
        Platform.runLater(() -> {
            if (cur >= pages.size()) cur = 0;
            draw();
            if (tray != null) tray.update(pages);
            if (shot != null) snapshots();
        });
        if (shot == null) timer.schedule(Trim::run, 20, TimeUnit.SECONDS);
    }

    void refresh() { Thread.ofPlatform().daemon().name("cgw-refresh").start(this::read); }

    void page(int d) { if (!pages.isEmpty()) { cur = ((cur + d) % pages.size() + pages.size()) % pages.size(); draw(); } }

    /** The mouse on the card window of the Windows 11 taskbar, in canvas units: the same buttons, hover and wheel as on the floating card (no dragging). */
    void input(TrayEvent e) {
        switch (e.kind()) {
            case MOVE -> { var h = ux(e.x()) < CardPainter.BTN; if (h != hot) { hot = h; draw(); } }
            case LEAVE -> { if (hot) { hot = false; draw(); } }
            case PRESS -> { if (ux(e.x()) < CardPainter.BTN) switch (CardPainter.hit(ux(e.x()), uy(e.y()))) { case REFRESH -> refresh(); case BACK -> page(-1); case FORWARD -> page(1); } }
            case WHEEL -> { if (e.wheel() != 0) page(e.wheel() < 0 ? 1 : -1); }
            case RIGHT -> { }
        }
    }

    /** The card is drawn at the largest size that fits the window, centred, on a ground of the card's own colour: a slot taller than the card shows no stripes. */
    void draw() {
        paint();
        if (embed != null) embed.show();
    }

    void paint() {
        var cw = canvas.getWidth();
        var ch = canvas.getHeight();
        if (cw <= 0 || ch <= 0) return;
        var g = canvas.getGraphicsContext2D();
        g.setFill(CardPainter.BG);
        g.fillRect(0, 0, cw, ch);
        drawScale = Math.min(cw / CardPainter.W, ch / CardPainter.H);
        offX = (cw - CardPainter.W * drawScale) / 2;
        offY = (ch - CardPainter.H * drawScale) / 2;
        g.save();
        g.translate(offX, offY);
        g.scale(drawScale, drawScale);
        var list = pages;
        CardPainter.draw(g, list.isEmpty() ? null : list.get(Math.min(cur, list.size() - 1)), cur, list.size(), hot, Instant.now());
        g.restore();
    }

    /** Every 30 s: the heartbeat (a gap means sleep or a freeze), how long the UI thread took to answer, and whether the screens changed, then a redraw. */
    void beat() {
        Diag.beat();
        var queued = System.nanoTime();
        Platform.runLater(() -> { Diag.latency(queued); Diag.screen(screens()); draw(); });
    }

    static String screens() {
        var b = Screen.getPrimary().getBounds();
        var w = Screen.getPrimary().getVisualBounds();
        return Screen.getScreens().size() + " screen(s), primary " + (int) b.getWidth() + "x" + (int) b.getHeight() + " usable x" + (int) w.getMinX() + "-" + (int) w.getMaxX()
            + " scale " + Screen.getPrimary().getOutputScaleX();
    }

    void show() { stage.show(); stage.toFront(); }

    void toggle() { Platform.runLater(() -> { if (embedded()) return; if (stage.isShowing()) stage.hide(); else show(); }); }

    void quit() { Platform.runLater(() -> { if (embed != null) embed.stop(); if (tray != null) tray.remove(); timer.shutdownNow(); Platform.exit(); System.exit(0); }); }

    /** One PNG per page, named after the page: the card as drawn, never a photo of the real screen. */
    void snapshots() {
        try {
            for (var i = 0; i < pages.size(); i++) {
                cur = i;
                draw();
                WritableImage fx = canvas.snapshot(null, null);
                var img = new BufferedImage((int) fx.getWidth(), (int) fx.getHeight(), BufferedImage.TYPE_INT_ARGB);
                for (var y = 0; y < img.getHeight(); y++) for (var x = 0; x < img.getWidth(); x++) img.setRGB(x, y, fx.getPixelReader().getArgb(x, y));
                ImageIO.write(img, "png", new File(shot + "-" + pages.get(i).code() + ".png"));
            }
        } catch (Exception e) { System.err.println("shot: " + e.getMessage()); }
        quit();
    }
}
