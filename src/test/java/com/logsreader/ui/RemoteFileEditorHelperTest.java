package com.logsreader.ui;

import com.logsreader.service.SshService;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemoteFileEditorHelperTest {

    @Test
    void buildsLineByLineDiffAndDetectsNoDifferences() {
        assertEquals("(No differences)", RemoteFileEditorWindow.buildSimpleDiff("a\nb", "a\nb"));

        String diff = RemoteFileEditorWindow.buildSimpleDiff("line1\nline2\nline3", "line1\nline2-edited\nline3");
        assertTrue(diff.contains("- L2: line2"));
        assertTrue(diff.contains("+ L2: line2-edited"));
    }

    @Test
    void computesDeterministicSha256Hex() {
        String hash = SshService.sha256Hex("hello".getBytes(StandardCharsets.UTF_8));
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", hash);
    }

    @Test
    void stripsAnsiEscapeCodesFromPtyOutput() {
        assertEquals("Enter value: ", ScriptRunnerWindow.stripAnsi("\u001B[32mEnter value: \u001B[0m"));
    }

    @Test
    void formatsFileArgumentTokensSafely() {
        assertEquals("base_gatare_aprescloture_16_12_2026.sql.gz",
                ScriptRunnerWindow.formatArgumentToken("base_gatare_aprescloture_16_12_2026.sql.gz"));
        assertEquals("'backup file.sql.gz'", ScriptRunnerWindow.formatArgumentToken("backup file.sql.gz"));
    }
}
