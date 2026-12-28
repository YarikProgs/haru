package net.aros.haru;

import com.google.gson.JsonParseException;
import net.aros.haru.translation.io.TranslationFileIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import picocli.CommandLine;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class HaruCliTest {
    @TempDir Path dir;

    private final StringWriter output = new StringWriter();
    private final CommandLine cli = new CommandLine(new HaruCli())
            .setOut(new PrintWriter(output)).setErr(new PrintWriter(output));

    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{", "{entries:[]}", "{\"entries\":[]} trailing",
            "{\"entries\":[{\"original\":\"Hi\",\"translations\":{\"ru\":\"Привет\"}},"})
    void malformedTranslationsAbortEvenForcedCompilation(String json) throws IOException {
        var source = Files.writeString(dir.resolve("a.haru"), "\"Hi\",");
        var translations = Files.writeString(dir.resolve("a.tr.json"), json);
        var binary = Files.writeString(dir.resolve("a.haruc"), "previous");
        try (var input = Files.newInputStream(translations)) {
            assertThrows(JsonParseException.class, () -> TranslationFileIO.importFile(input));
        }
        assertNotEquals(0, cli.execute("-f", source.toString()));
        assertEquals(json, Files.readString(translations));
        assertEquals("previous", Files.readString(binary));
    }

    @ParameterizedTest
    @ValueSource(strings = {"-t", "-o"})
    void sourceCannotBeAnOutput(String flag) throws IOException {
        var source = Files.writeString(dir.resolve("a.haru"), "\"Hi\",");
        assertEquals(HaruCli.EX_NOINPUT, cli.execute(flag, dir.resolve("./a.haru").toString(), source.toString()));
        assertEquals("\"Hi\",", Files.readString(source));
    }

    @Test
    void rejectsOverlappingOutputsIncludingDefaultPaths() throws IOException {
        var source = Files.writeString(dir.resolve("a.haru"), "\"Hi\",");
        var translations = dir.resolve("a.tr.json");
        assertEquals(HaruCli.EX_NOINPUT, cli.execute("-o", translations.toString(), source.toString()));
        assertFalse(Files.exists(translations));
    }

    @Test
    void rejectsHardLinkToSource() throws IOException {
        var source = Files.writeString(dir.resolve("a.haru"), "\"Hi\",");
        Files.createLink(dir.resolve("a.haruc"), source);
        assertEquals(HaruCli.EX_NOINPUT, cli.execute("-f", source.toString()));
        assertEquals("\"Hi\",", Files.readString(source));
    }

    @Test
    void oversizedProgramLeavesPreviousFilesIntact() throws IOException {
        var source = Files.writeString(dir.resolve("a.haru"), "'a', \"Hi\"\n".repeat(1366));
        var binary = Files.writeString(dir.resolve("a.haruc"), "previous");
        var translations = Files.writeString(dir.resolve("a.tr.json"), "{\"entries\":[]}");
        assertNotEquals(0, cli.execute("-f", source.toString()));
        assertEquals("previous", Files.readString(binary));
        assertEquals("{\"entries\":[]}", Files.readString(translations));
    }

    @Test
    void versionMatchesBuild() {
        assertEquals(0, cli.execute("--version"));
        assertEquals("haru " + System.getProperty("haru.version"), output.toString().trim());
    }
}
