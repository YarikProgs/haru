package net.aros.haru.compile.io;

import net.aros.haru.Haru;
import net.aros.haru.compile.CompiledProgram;
import net.aros.haru.compile.Instruction;
import net.aros.haru.diagnostic.DiagnosticCollector;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;

import static net.aros.haru.compile.io.IOUtil.MAX_ARRAY_LENGTH;
import static org.junit.jupiter.api.Assertions.*;

class ProgramIOTest {
    private static CompiledProgram compile(String source) {
        return Haru.compile(source, new DiagnosticCollector(), null, null).orElseThrow();
    }

    private static CompiledProgram roundTrip(String source) throws IOException {
        var compiled = compile(source);
        var out = new ByteArrayOutputStream();
        ProgramIO.exportFile(source, compiled, out);
        var in = new ByteArrayInputStream(out.toByteArray());
        assertTrue(ProgramIO.isFreshHeader(source, in, new DiagnosticCollector()));
        return ProgramIO.importFile(compiled.translationFile(), in);
    }

    @Test
    void acceptsLimitAndRejectsExtraInstruction() throws IOException {
        String source = "'a', \"Hi\"\n".repeat(1365);
        assertEquals(MAX_ARRAY_LENGTH, roundTrip(source).instructions().length);
        var oversized = source + "end.";
        assertThrows(IOException.class, () ->
                ProgramIO.exportFile(oversized, compile(oversized), new ByteArrayOutputStream()));
    }

    @Test
    void stringLimitCountsUtf8Bytes() throws IOException {
        String literal = "я".repeat(MAX_ARRAY_LENGTH / 2);
        assertEquals(literal, roundTrip("'" + literal + "',").literals()[0]);
        var oversized = "'" + literal + "x',";
        assertThrows(IOException.class, () ->
                ProgramIO.exportFile(oversized, compile(oversized), new ByteArrayOutputStream()));
    }

    @Test
    void rejectsOversizedNestedArray() {
        var instructions = new Instruction[]{new Instruction.ParallelLines(new int[MAX_ARRAY_LENGTH + 1])};
        var out = new DataOutputStream(new ByteArrayOutputStream());
        assertThrows(IOException.class, () -> InstructionIO.writeInstructions(out, instructions));
    }

    @Test
    void cachedComparisonsKeepDedicatedOpcodes() throws IOException {
        String source = "0 / 0 <= 1, 1 >= 0 / 0";
        assertArrayEquals(compile(source).instructions(), roundTrip(source).instructions());
    }
}
