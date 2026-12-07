package com.logsreader.service;

import javax.imageio.ImageIO;
import java.awt.Image;
import java.awt.SystemTray;
import java.awt.Toolkit;
import java.awt.TrayIcon;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Displays native Windows system-tray toast notifications when new errors appear in live logs,
 * with per-source rate limiting to avoid notification floods.
 */
public class NotificationService {
    private static final long COOLDOWN_MILLIS = 8_000L;

    private final Map<String, Long> lastNotifiedBySource = new ConcurrentHashMap<>();
    private final long cooldownMillis;
    private TrayIcon trayIcon;
    private boolean initialized = false;

    public NotificationService() {
        this(COOLDOWN_MILLIS);
    }

    public NotificationService(long cooldownMillis) {
        this.cooldownMillis = cooldownMillis;
    }

    /**
     * Notifies the user about new errors for a given log source if outside the cooldown window.
     */
    public void notifyError(String sourceKey, String sourceLabel, long newErrorCount, String sampleLine) {
        if (newErrorCount <= 0) {
            return;
        }
        long now = System.currentTimeMillis();
        if (!shouldNotify(sourceKey, now)) {
            return;
        }
        String title = "Error in " + sourceLabel;
        String body = formatMessage(newErrorCount, sampleLine);
        showTrayMessage(title, body);
    }

    public boolean shouldNotify(String sourceKey, long nowMillis) {
        Long last = lastNotifiedBySource.get(sourceKey);
        if (last != null && (nowMillis - last) < cooldownMillis) {
            return false;
        }
        lastNotifiedBySource.put(sourceKey, nowMillis);
        return true;
    }

    public static String formatMessage(long errorCount, String sampleLine) {
        String preview = sampleLine == null ? "" : sampleLine.trim();
        if (preview.length() > 160) {
            preview = preview.substring(0, 157) + "...";
        }
        String prefix = errorCount == 1
                ? "1 new ERROR detected:"
                : errorCount + " new ERROR lines detected:";
        return preview.isEmpty() ? prefix : prefix + "\n" + preview;
    }

    private synchronized void showTrayMessage(String title, String body) {
        ensureTrayIcon();
        if (trayIcon != null) {
            trayIcon.displayMessage(title, body, TrayIcon.MessageType.ERROR);
        }
        try {
            Toolkit.getDefaultToolkit().beep();
        } catch (Exception ignored) {
        }
    }

    private void ensureTrayIcon() {
        if (initialized) {
            return;
        }
        initialized = true;
        if (!SystemTray.isSupported()) {
            return;
        }
        try {
            Image img = loadIconImage();
            TrayIcon icon = new TrayIcon(img, "Linux Logs Reader");
            icon.setImageAutoSize(true);
            SystemTray.getSystemTray().add(icon);
            this.trayIcon = icon;
        } catch (Exception ignored) {
        }
    }

    private static Image loadIconImage() {
        try (InputStream in = NotificationService.class.getResourceAsStream("/icons/app-icon.png")) {
            if (in != null) {
                return ImageIO.read(in);
            }
        } catch (Exception ignored) {
        }
        return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
    }

    public synchronized void dispose() {
        if (trayIcon != null && SystemTray.isSupported()) {
            try {
                SystemTray.getSystemTray().remove(trayIcon);
            } catch (Exception ignored) {
            }
            trayIcon = null;
        }
    }
}
