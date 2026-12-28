package net.aros.haru;

import net.aros.haru.diagnostic.DiagnosticCollector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class CompilerTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "let a = a", "let a = \"{a}\"", "let a = \"{b}\"\nlet b = \"{a}\"",
            "\"<b>{a}</b>\",\nextern a", "export text = \"{a}\"\nlet a = 1",
            "block { \"{a}\",; }\nlet a = 1", "do block\nlet a = 1\nblock { \"{a}\",; }",
            "do outer\nlet a = 1\nouter { if true { do inner; } }\ninner { \"{a}\",; }"
    })
    void rejectsReferencesBeforeDeclaration(String source) {
        var d = new DiagnosticCollector();
        assertTrue(Haru.compile(source, d, null, null).isEmpty());
        assertTrue(d.diagnostics().stream().anyMatch(e -> e.message().contains("variable") && e.span() != null),
                () -> d.diagnostics().toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "let a = true\nlet b = false", "extern x\nx + 1, \"hello\"", "actor(), \"hello\"",
            "extern x\nlet a = \"<b>{x}</b>\"\nexport text = \"{a}\"\ndo block\nblock { \"{a}\",; }",
            "let a = \"\\{a}\"", "let a = 1\ndo outer\nouter { do inner; }\ninner { \"{a}\",; do outer; }"
    })
    void acceptsValidExpressions(String source) {
        var d = new DiagnosticCollector();
        assertTrue(Haru.compile(source, d, null, null).isPresent(), () -> d.diagnostics().toString());
    }

    @Test
    void escapedDelimitersAndBackslashes() {
        var d = new DiagnosticCollector();
        var program = Haru.compile("""
                'I\\'m here', "He said \\"hi\\"", 'end\\\\'
                """, d, null, null).orElseThrow(() -> new AssertionError(d.diagnostics()));
        assertArrayEquals(new String[]{"I'm here", "end\\"}, program.literals());
        assertEquals("He said \"hi\"", program.translationFile().entries().getFirst().original().raw());
    }
}
