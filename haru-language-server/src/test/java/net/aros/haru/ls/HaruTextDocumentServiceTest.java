package net.aros.haru.ls;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.LanguageClient;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class HaruTextDocumentServiceTest {
    private final HaruTextDocumentService service = new HaruTextDocumentService();
    private final TextDocumentIdentifier document = new TextDocumentIdentifier("file:///dialogue.haru");
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    private void open(String source) {
        service.connect((LanguageClient) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{LanguageClient.class}, (proxy, method, args) -> {
                    if (method.getName().equals("publishDiagnostics"))
                        diagnostics.addAll(((PublishDiagnosticsParams) args[0]).getDiagnostics());
                    return null;
                }));
        service.didOpen(new DidOpenTextDocumentParams(new TextDocumentItem(document.getUri(), "haru", 1, source)));
    }

    private List<Range> rename(int line, int column) {
        var params = new RenameParams(document, new Position(line, column), "newName");
        return service.rename(params).join().getChanges().get(document.getUri())
                .stream().map(TextEdit::getRange).toList();
    }

    private static Range name(int line, int column) {
        return new Range(new Position(line, column), new Position(line, column + 4));
    }

    @Test
    void renameUsesSourceOffsetsAndSeparatesSymbolKinds() {
        String text = "\"hi\\n\\t\\\"\\\\ \\{literal} <b>{name}</b>\",";
        open("let name = 1\n" + text + "\nname()\ndo name\nname { name(); }\nexport name = 1");
        assertTrue(diagnostics.isEmpty(), diagnostics::toString);
        assertEquals(List.of(name(0, 4), name(1, text.indexOf("name"))), rename(0, 4));
        assertEquals(List.of(name(2, 0), name(4, 7)), rename(2, 0));
        assertEquals(List.of(name(3, 3), name(4, 0)), rename(4, 0));
        assertEquals(List.of(name(5, 7)), rename(5, 7));
    }

    @Test
    void automaticSemicolonPointsAtEndOfPreviousLine() {
        open("if 1\n{\nend.\n}");
        assertFalse(diagnostics.isEmpty());
        assertEquals(new Position(0, 4), diagnostics.getFirst().getRange().getStart());
        for (var diagnostic : diagnostics) {
            assertTrue(diagnostic.getRange().getStart().getCharacter() >= 0);
            assertTrue(diagnostic.getRange().getEnd().getCharacter() >= 0);
        }
    }
}
