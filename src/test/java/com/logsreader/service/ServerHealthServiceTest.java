package com.logsreader.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ServerHealthServiceTest {

    @Test
    void parsesHealthReportAndGeneratesActionableRecommendations() {
        String sample = """
                ===UPTIME===
                 14:40:01 up 12 days,  3:15,  1 user,  load average: 6.40, 5.10, 4.20
                ===CORES===
                4
                ===FREE===
                              total        used        free      shared  buff/cache   available
                Mem:          16000       14200         400         120        1400        1800
                Swap:          4096        2048        2048
                ===DISK===
                Filesystem      Size  Used Avail Use% Mounted on
                /dev/sda1        50G   46G  4.0G  92% /
                ===PS===
                  PID  PPID %CPU %MEM COMMAND
                 1234     1 95.0 12.0 postgres
                ===PG===
                pid | duration | state | query
                ===WEB===
                PHP OPcache: DISABLED
                httpd processes: 18
                """;

        ServerHealthService.HealthReport report = ServerHealthService.parseReport(sample);
        assertEquals(4, report.cpuCores());
        assertEquals(16000, report.memTotalMb());
        assertEquals(14200, report.memUsedMb());
        assertEquals(1800, report.memAvailableMb());
        assertEquals(4096, report.swapTotalMb());
        assertEquals(2048, report.swapUsedMb());
        assertTrue(report.recommendations().stream().anyMatch(r -> r.contains("High CPU load")));
        assertTrue(report.recommendations().stream().anyMatch(r -> r.contains("RAM usage is high")));
        assertTrue(report.recommendations().stream().anyMatch(r -> r.contains("Swap usage is elevated")));
        assertTrue(report.recommendations().stream().anyMatch(r -> r.contains("92%")));
        assertTrue(report.recommendations().stream().anyMatch(r -> r.contains("OPcache")));
    }

    @Test
    void buildsSafeOptimizationCommandsWithSudoPrefix() {
        assertEquals("sudo -n sh -c 'sync && echo 3 > /proc/sys/vm/drop_caches'",
                ServerHealthService.buildDropCachesCommand("sudo -n "));
        assertEquals("sudo -n journalctl --vacuum-time=7d",
                ServerHealthService.buildVacuumJournalCommand("sudo -n "));
        assertEquals("sudo -n su - postgres -c \"psql -c 'VACUUM ANALYZE;'\"",
                ServerHealthService.buildPostgresVacuumCommand("sudo -n "));
        assertTrue(ServerHealthService.buildRestartServiceCommand("httpd", "sudo -n ").contains("'httpd'"));
    }
}
