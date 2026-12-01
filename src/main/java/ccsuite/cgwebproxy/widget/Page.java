package ccsuite.cgwebproxy.widget;

import java.time.Duration;
import java.time.Instant;

import lombok.Data;
import lombok.experimental.Accessors;

/** One card page: an account (or the pool) with its daily image quota and the 24 hour window it sits in. */
@Data @Accessors(fluent = true)
public class Page {
    static final long DAY = 24 * 3600L;
    String code = "?", email = "", error;
    int cap, remaining;
    /** End of the window; null when unknown. */
    Instant resetAt;
    boolean pool;
    /** For the pool page: the mean elapsed share of the windows that have started. */
    double poolElapsed;

    public int used() { return Math.max(0, cap - remaining); }

    public double usedPct() { return cap <= 0 ? 0 : used() * 100.0 / cap; }

    static double clamp(double v) { return Math.max(0, Math.min(100, v)); }

    public double elapsedPct(Instant now) {
        if (pool) return poolElapsed;
        return resetAt == null ? 0 : clamp((DAY - Duration.between(now, resetAt).getSeconds()) * 100.0 / DAY);
    }

    /** Pace: how much of the quota is gone against how much of the window is gone. Over 100 means running out early. */
    public double pace(Instant now) {
        var e = elapsedPct(now);
        return e > 0.05 ? usedPct() / e * 100 : 0;
    }

    public String left(Instant now) {
        if (resetAt == null) return "--";
        var d = Duration.between(now, resetAt);
        if (d.isNegative() || d.isZero()) return "Now";
        return d.toHours() > 0 ? "%dh%02d".formatted(d.toHours(), d.toMinutesPart()) : "%dm".formatted(Math.max(1, d.toMinutes()));
    }
}
