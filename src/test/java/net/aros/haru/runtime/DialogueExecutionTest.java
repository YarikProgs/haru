package net.aros.haru.runtime;

import net.aros.haru.Haru;
import net.aros.haru.diagnostic.DiagnosticCollector;
import net.aros.haru.link.LinkedProgram;
import net.aros.haru.value.HaruFunction;
import net.aros.haru.value.Value;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.aros.haru.value.Value.*;
import static org.junit.jupiter.api.Assertions.*;

class DialogueExecutionTest {
    @Test
    void parallelPreservesEachLinesArguments() throws DialogueException {
        var player = run("""
                parallel {
                    1, 2
                    3,
                    4, 5, 6
                }
                """, Map.of());
        assertArrayEquals(new Value[][]{
                {number(1), number(2)},
                {number(3)},
                {number(4), number(5), number(6)}
        }, player.group);
    }

    @Test
    void nullEqualsOnlyNullInEitherOrder() throws DialogueException {
        var player = run("""
                null == null, null == 123, 123 == null, null != 123, null == 'x', null == "x"
                """, Map.of());
        assertArrayEquals(new Value[]{TRUE, FALSE, FALSE, TRUE, FALSE, FALSE}, player.line);
    }

    @Test
    void logicalOperatorsReturnBooleans() throws DialogueException {
        var or = run("""
                false or false, false or true, true or false, true or true;
                """, Map.of());
        var and = run("""
                false and false, false and true, true and false, true and true;
                """, Map.of());
        assertArrayEquals(new Value[]{FALSE, TRUE, TRUE, TRUE}, or.line);
        assertArrayEquals(new Value[]{FALSE, FALSE, FALSE, TRUE}, and.line);
        assertEquals(TRUE, FALSE.or(TRUE));
    }

    @Test
    void logicalOperatorsEvaluateOnlyRequiredCallsInOrder() throws DialogueException {
        var calls = new ArrayList<Value>();
        HaruFunction probe = (player, args) -> {
            calls.add(args[0]);
            return args[0];
        };
        var player = run("""
                7, false and probe(1), true or probe(2), null || probe(3), 1 && probe(4), 0 or probe(5) and probe(6)
                """, Map.of("probe", probe));
        assertEquals(List.of(number(3), number(4), number(5), number(6)), calls);
        assertArrayEquals(new Value[]{number(7), FALSE, TRUE, TRUE, TRUE, TRUE}, player.line);
    }

    @Test
    void unorderedComparisonsAreFalseAndEqualBoundsAreInclusive() throws DialogueException {
        var player = run("""
                let n = 0 / 0
                n <= 1, n >= 1, 1 <= n, 1 >= n, 1 <= 1, 1 >= 1, 1 <= 2, 1 >= 2
                """, Map.of());
        assertArrayEquals(new Value[]{FALSE, FALSE, FALSE, FALSE, TRUE, TRUE, TRUE, FALSE}, player.line);
    }

    private static Player run(String source, Map<String, HaruFunction> functions) throws DialogueException {
        var diagnostics = new DiagnosticCollector();
        var linked = Haru.compile(source, diagnostics, null, null)
                .flatMap(program -> Haru.link(program, diagnostics, linker -> linker.defineAll(functions)))
                .orElseThrow(() -> new AssertionError(diagnostics.diagnostics()));
        var player = new Player(linked);
        for (int i = 0; i < 100 && !player.isDone(); i++) player.update();
        assertTrue(player.isDone());
        return player;
    }

    private static final class Player extends AbstractDialoguePlayer {
        private Value[] line;
        private Value[][] group;

        Player(LinkedProgram program) throws DialogueException {
            super(program, Map.of(), (player, locale) -> fail("Unexpected render"), FuzzyPolicy.USE_ORIGINAL);
        }

        @Override
        public void onSingleLine(Value[] args) {
            line = args;
            resume();
        }

        @Override
        public void onMultipleLines(Value[][] args) {
            group = args;
            resume();
        }
    }
}
