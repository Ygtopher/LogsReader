package com.logsreader.service;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects Linux server CPU, RAM, swap, disk, top process, PostgreSQL, and PHP/Apache
 * health metrics over SSH and builds safe, explicit maintenance commands.
 */
public class ServerHealthService {
    private static final Pattern LOAD_PATTERN = Pattern.compile("load average[s]?:\\s*([0-9.]+)");

    public record HealthReport(
            String uptimeLine,
            int cpuCores,
            long memTotalMb,
            long memUsedMb,
            long memAvailableMb,
            long swapTotalMb,
            long swapUsedMb,
            String diskOutput,
            String topProcessesOutput,
            String postgresQueriesOutput,
            String webPhpStatus,
            List<String> recommendations
    ) {
    }

    /**
     * Builds a single batched shell command that collects server health sections cleanly.
     */
    public static String buildDiagnosticsCommand(String sudoPrefix) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        return "echo '===UPTIME==='; uptime; "
                + "echo '===CORES==='; nproc 2>/dev/null || grep -c ^processor /proc/cpuinfo 2>/dev/null || echo 1; "
                + "echo '===FREE==='; free -m; "
                + "echo '===DISK==='; df -h -x tmpfs -x devtmpfs 2>/dev/null || df -h; "
                + "echo '===PS==='; ps -eo pid,ppid,%cpu,%mem,comm --sort=-%cpu 2>/dev/null | head -n 12 || ps aux | head -n 12; "
                + "echo '===PG==='; if command -v psql >/dev/null 2>&1; then "
                + prefix + "su - postgres -c \"psql -c \\\"SELECT pid, now() - query_start AS duration, state, left(query, 100) AS query FROM pg_stat_activity WHERE state <> 'idle' ORDER BY duration DESC LIMIT 10;\\\"\" 2>/dev/null || echo 'PostgreSQL query check unavailable'; "
                + "else echo 'PostgreSQL not installed'; fi; "
                + "echo '===WEB==='; "
                + "if command -v php >/dev/null 2>&1; then php -r \"echo (function_exists('opcache_get_status') && @opcache_get_status() ? 'PHP OPcache: ENABLED' : 'PHP OPcache: DISABLED') . PHP_EOL;\"; else echo 'PHP: not installed'; fi; "
                + "echo \"httpd processes: $(pgrep -c httpd 2>/dev/null || echo 0)\"";
    }

    public HealthReport collect(SshService ssh) throws Exception {
        String raw = ssh.executeCommand(buildDiagnosticsCommand(ssh.sudoPrefix()));
        return parseReport(raw);
    }

    public static HealthReport parseReport(String raw) {
        String uptimeLine = extractSection(raw, "UPTIME").trim();
        int cores = parseIntSafe(extractSection(raw, "CORES").trim(), 1);
        String freeSection = extractSection(raw, "FREE");
        long[] mem = parseFreeLine(freeSection, "Mem:");
        long[] swap = parseFreeLine(freeSection, "Swap:");
        String disk = extractSection(raw, "DISK").trim();
        String ps = extractSection(raw, "PS").trim();
        String pg = extractSection(raw, "PG").trim();
        String web = extractSection(raw, "WEB").trim();

        List<String> recs = buildRecommendations(uptimeLine, cores, mem, swap, disk, web);
        return new HealthReport(
                uptimeLine,
                cores,
                mem[0], mem[1], mem[2],
                swap[0], swap[1],
                disk,
                ps,
                pg,
                web,
                recs
        );
    }

    public static List<String> buildRecommendations(
            String uptimeLine,
            int cores,
            long[] mem,
            long[] swap,
            String diskOutput,
            String webStatus
    ) {
        List<String> recs = new ArrayList<>();
        Matcher m = LOAD_PATTERN.matcher(uptimeLine == null ? "" : uptimeLine);
        if (m.find()) {
            try {
                double load1 = Double.parseDouble(m.group(1));
                if (load1 > Math.max(1, cores)) {
                    recs.add(String.format("High CPU load (%.2f across %d core(s)) — inspect Top Processes or active PostgreSQL queries.", load1, cores));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        if (mem[0] > 0) {
            double usedPct = (mem[1] * 100.0) / mem[0];
            if (usedPct >= 85.0) {
                recs.add(String.format("RAM usage is high (%.0f%%) — consider freeing Linux page cache or checking top memory processes.", usedPct));
            }
        }
        if (swap[0] > 0 && swap[1] > (swap[0] * 0.30)) {
            recs.add(String.format("Swap usage is elevated (%d MB / %d MB) — server may be thrashing.", swap[1], swap[0]));
        }
        if (diskOutput != null) {
            for (String line : diskOutput.lines().toList()) {
                Matcher dm = Pattern.compile("\\b(\\d{2,3})%\\s+(/\\S*)").matcher(line);
                if (dm.find()) {
                    int pct = Integer.parseInt(dm.group(1));
                    if (pct >= 85) {
                        recs.add("Disk usage on " + dm.group(2) + " is at " + pct + "% — run Journal Vacuum or clean old logs.");
                    }
                }
            }
        }
        if (webStatus != null && webStatus.contains("PHP OPcache: DISABLED")) {
            recs.add("PHP OPcache appears disabled — enabling opcache.enable=1 in php.ini significantly speeds up PHP apps.");
        }
        if (recs.isEmpty()) {
            recs.add("Server CPU, RAM, swap, and disk look healthy.");
        }
        return recs;
    }

    public static String buildDropCachesCommand(String sudoPrefix) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        return prefix + "sh -c 'sync && echo 3 > /proc/sys/vm/drop_caches'";
    }

    public static String buildVacuumJournalCommand(String sudoPrefix) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        return prefix + "journalctl --vacuum-time=7d";
    }

    public static String buildPostgresVacuumCommand(String sudoPrefix) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        return prefix + "su - postgres -c \"psql -c 'VACUUM ANALYZE;'\"";
    }

    public static String buildRestartServiceCommand(String serviceName, String sudoPrefix) {
        String prefix = sudoPrefix == null ? "" : sudoPrefix;
        String safeService = SshService.shellQuote(serviceName);
        return prefix + "sh -c \"systemctl restart " + safeService + " 2>/dev/null || service " + safeService + " restart\"";
    }

    private static String extractSection(String raw, String name) {
        if (raw == null) {
            return "";
        }
        String marker = "===" + name + "===";
        int start = raw.indexOf(marker);
        if (start < 0) {
            return "";
        }
        int contentStart = start + marker.length();
        int next = raw.indexOf("===", contentStart);
        return next < 0 ? raw.substring(contentStart) : raw.substring(contentStart, next);
    }

    private static long[] parseFreeLine(String freeSection, String rowLabel) {
        long[] result = new long[]{0, 0, 0};
        if (freeSection == null) {
            return result;
        }
        for (String line : freeSection.lines().toList()) {
            String trimmed = line.trim();
            if (trimmed.startsWith(rowLabel)) {
                String[] parts = trimmed.split("\\s+");
                if (parts.length >= 3) {
                    result[0] = parseLongSafe(parts[1]);
                    result[1] = parseLongSafe(parts[2]);
                }
                if (parts.length >= 7) {
                    result[2] = parseLongSafe(parts[6]);
                } else if (parts.length >= 4) {
                    result[2] = parseLongSafe(parts[3]);
                }
                break;
            }
        }
        return result;
    }

    private static int parseIntSafe(String s, int fallback) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static long parseLongSafe(String s) {
        try {
            return Long.parseLong(s.trim());
        } catch (Exception ex) {
            return 0L;
        }
    }
}
