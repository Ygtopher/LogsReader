package com.logsreader.service;

import com.logsreader.model.AuthType;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshServiceStreamTest {

    @Test
    void flushesTrailingPartialLineWithoutWaitingForNextLog() throws Exception {
        PipedOutputStream out = new PipedOutputStream();
        PipedInputStream in = new PipedInputStream(out);
        AtomicBoolean stopped = new AtomicBoolean(false);
        List<String> lines = new CopyOnWriteArrayList<>();
        CountDownLatch firstBlockArrived = new CountDownLatch(4);

        Thread t = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                SshService.readStreamLines(reader, stopped, line -> {
                    lines.add(line);
                    firstBlockArrived.countDown();
                }, 40L);
            } catch (Exception ignored) {
            }
        });
        t.start();

        String firstBlock = "====== CURL REQUEST ======\n"
                + "Response:\n"
                + "\t\tCURL Errno: 28\n"
                + "\t\tCURL Error: Connection timed out after 60001 milliseconds";
        out.write(firstBlock.getBytes(StandardCharsets.UTF_8));
        out.flush();

        assertTrue(firstBlockArrived.await(2, TimeUnit.SECONDS),
                "Expected trailing line without newline to flush immediately");
        assertEquals(List.of(
                "====== CURL REQUEST ======",
                "Response:",
                "\t\tCURL Errno: 28",
                "\t\tCURL Error: Connection timed out after 60001 milliseconds"
        ), lines);

        // Next log starts with a newline terminator for the previous block plus its header
        out.write("\n====== CURL REQUEST 2 ======\n".getBytes(StandardCharsets.UTF_8));
        out.flush();
        out.close();
        t.join(2000);

        assertEquals(List.of(
                "====== CURL REQUEST ======",
                "Response:",
                "\t\tCURL Errno: 28",
                "\t\tCURL Error: Connection timed out after 60001 milliseconds",
                "====== CURL REQUEST 2 ======"
        ), lines);
    }

    @Test
    void handlesStandardUnixAndWindowsLineEndings() throws Exception {
        List<String> lines = new CopyOnWriteArrayList<>();
        String input = "line1\nline2\r\n\nline4\r\n";
        SshService.readStreamLines(new StringReader(input), new AtomicBoolean(false), lines::add, 20L);
        assertEquals(List.of("line1", "line2", "", "line4"), lines);
    }

    @Test
    void buildsScriptExecutionCommandsSafely() {
        assertEquals("cd '/usr/share/adbanking/web' && bash -- 'deploy.sh'",
                SshService.buildScriptCommand("/usr/share/adbanking/web/deploy.sh", "", ""));
        assertEquals("cd '/tmp' && sudo -n sh -- 'load_bd_v2.sh' base_gatare_aprescloture_16_12_2026.sql.gz",
                SshService.buildScriptCommand("/tmp/load_bd_v2.sh",
                        " base_gatare_aprescloture_16_12_2026.sql.gz ", "sudo -n ", "sh"));
    }

    @Test
    void handlesKeyboardInteractivePasswordAnd2faPrompts() {
        SshService.InteractiveUserInfo info = new SshService.InteractiveUserInfo(
                "root@10.0.0.1",
                AuthType.PASSWORD,
                "my-secret",
                "",
                (target, instruction, promptText, echo) -> "123456"
        );

        String[] answers = info.promptKeyboardInteractive(
                "root@10.0.0.1",
                "",
                "",
                new String[]{"Password: ", "Verification code: "},
                new boolean[]{false, false}
        );

        assertEquals(2, answers.length);
        assertEquals("my-secret", answers[0]);
        assertEquals("123456", answers[1]);
    }
}
