package net.aros.haru;

import com.google.gson.JsonParseException;
import net.aros.haru.compile.CompiledProgram;
import net.aros.haru.compile.Instruction;
import net.aros.haru.compile.io.ProgramIO;
import net.aros.haru.diagnostic.DiagnosticCollector;
import net.aros.haru.link.LinkedProgram;
import net.aros.haru.translation.TranslationFile;
import net.aros.haru.translation.io.TranslationFileIO;
import org.jetbrains.annotations.NotNull;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.Callable;
import java.util.function.UnaryOperator;

import static net.aros.haru.diagnostic.DiagnosticRenderer.render;

@CommandLine.Command(
        name = "haru",
        mixinStandardHelpOptions = true,
        versionProvider = HaruCli.Version.class,
        description = "A dialogue-specific programming language",
        sortOptions = false,
        optionListHeading = "%nOptions:%n",
        parameterListHeading = "%nArguments:%n"
)
public class HaruCli implements Callable<Integer> {
    public static final int EX_NOINPUT = 60;
    public static final int EX_DATAERR = 65;

    @CommandLine.Parameters(arity = "1", paramLabel = "<path>", description = "Path to .haru file")
    private Path path;

    @CommandLine.Option(names = {"-t", "--translation"}, description = "Path to the translation file. Default: <path>.tr.json")
    private Path translationPath;

    @CommandLine.Option(names = {"-o", "--output"}, description = "Path to the binary file. Default: <path>.haruc")
    private Path outputPath;

    @CommandLine.Option(names = {"-p", "--show-program"}, description = "Show program on successful compilation. Default: no")
    private boolean showProgram;

    @CommandLine.Option(names = {"-f", "--force"}, description = "Always recompile even if fresh binary is present. Default: no")
    private boolean force;

    public static class Version implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() throws IOException {
            var properties = new Properties();
            try (var stream = HaruCli.class.getResourceAsStream("version.properties")) {
                if (stream != null) properties.load(stream);
            }
            return new String[]{"haru " + properties.getProperty("version", "dev")};
        }
    }

    public static void main(String[] args) {
        System.exit(new CommandLine(new HaruCli()).execute(args));
    }

    private void showProgram(@NotNull CompiledProgram program) {
        showCategory("  Instructions  ", () -> {
            for (Instruction instruction : program.instructions()) {
                System.out.println("* " + instruction);
            }
        });
        showCategory("    Literals    ", () -> {
            for (String literal : program.literals()) {
                System.out.println("* " + literal);
            }
        });
        showCategory("    Exports     ", ()
                -> program.exports().forEach((name, value) -> System.out.println("* " + name + " = " + value)));
        showCategory("     Slots      ", ()
                -> program.slots().forEach((name, slot) -> System.out.println("* " + name + " = " + slot)));
        showCategory(" Function slots ", ()
                -> program.functionSlots().forEach((name, slot) -> System.out.println("* " + name + " = " + slot)));
    }

    private static void showCategory(String category, Runnable printing) {
        System.out.println("\n===" + category + "===");
        System.out.println("-----------------------");
        printing.run();
        System.out.println("-----------------------");
    }

    private void export(String source, CompiledProgram program) throws IOException {
        // Finish serialization (including size checks) before truncating either output.
        var binary = new ByteArrayOutputStream();
        ProgramIO.exportFile(source, program, binary);
        var translations = new ByteArrayOutputStream();
        TranslationFileIO.exportFile(program.translationFile(), translations);
        try (var stream = Files.newOutputStream(translationPath)) {
            translations.writeTo(stream);
        }
        try (var stream = Files.newOutputStream(outputPath)) {
            binary.writeTo(stream);
        }
    }

    @Override
    public Integer call() throws IOException {
        int ex = checkPaths();
        if (ex != 0) return ex;

        return compileFile();
    }

    private int checkPaths() throws IOException {
        if (Files.notExists(path)) {
            System.err.println("File not found: " + path);
            return EX_NOINPUT;
        }
        if (!Files.isRegularFile(path)) {
            System.err.println("Not a file: " + path);
            return EX_NOINPUT;
        }
        if (translationPath == null) translationPath = makeTranslationPath(path);
        if (outputPath == null) outputPath = makeOutputPath(path);
        for (Path output : new Path[]{translationPath, outputPath}) {
            if (Files.exists(output, LinkOption.NOFOLLOW_LINKS) && !Files.isRegularFile(output)) {
                System.err.println("Not a file: " + output);
                return EX_NOINPUT;
            }
        }
        if (sameFile(path, translationPath) || sameFile(path, outputPath) || sameFile(translationPath, outputPath)) {
            System.err.println("Source, translation and binary paths must be distinct");
            return EX_NOINPUT;
        }
        return 0;
    }

    private static boolean sameFile(Path a, Path b) throws IOException {
        if (Files.exists(a) && Files.exists(b)) return Files.isSameFile(a, b);
        // New outputs may share a parent through different directory aliases.
        return a.getFileName().equals(b.getFileName())
                && Files.isSameFile(a.toAbsolutePath().getParent(), b.toAbsolutePath().getParent());
    }

    private Path makeTranslationPath(Path path) {
        String filename = path.getFileName().toString();
        String sibling = filename.endsWith(".haru")
                ? filename.substring(0, filename.length() - 5) + ".tr.json"
                : filename + ".tr.json";
        return path.resolveSibling(sibling);
    }

    private Path makeOutputPath(Path path) {
        String filename = path.getFileName().toString();
        String sibling = filename.endsWith(".haru")
                ? filename + "c"
                : filename + ".haruc";
        return path.resolveSibling(sibling);
    }

    private int compileFile() throws IOException {
        DiagnosticCollector diagnosticCollector = new DiagnosticCollector();
        String source = Files.readString(path);
        int status = compileOrImport(source, diagnosticCollector);
        System.out.println(render(diagnosticCollector.diagnostics(), path, source));
        return status;
    }

    private Optional<CompiledProgram> importProgram(String source, TranslationFile translationFile, DiagnosticCollector diagnosticCollector) {
        if (force) return Optional.empty();
        if (!Files.exists(outputPath))
            return Optional.empty();
        try (InputStream bis = Files.newInputStream(outputPath)) {
            if (!ProgramIO.isFreshHeader(source, bis, diagnosticCollector))
                return Optional.empty();
            return Optional.of(ProgramIO.importFile(translationFile, bis));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    private int compileOrImport(String source, DiagnosticCollector diagnosticCollector) throws IOException {
        Optional<TranslationFile> translationFile = importTranslationFile();
        Optional<CompiledProgram> compiledProgram = translationFile
                .flatMap(tf -> importProgram(source, tf, diagnosticCollector))
                .or(() -> compile(source, diagnosticCollector, translationFile.orElse(null)));

        if (compiledProgram.isEmpty()) {
            return EX_DATAERR;
        }

        LinkedProgram program = Haru.link(compiledProgram.get(), diagnosticCollector, UnaryOperator.identity()).orElse(null);
        if (program == null) return EX_DATAERR;

        if (showProgram) showProgram(program.program());
        export(source, program.program());
        return 0;
    }

    private Optional<CompiledProgram> compile(String source, DiagnosticCollector diagnosticCollector, TranslationFile translationFile) {
        return Haru.compile(
                source,
                diagnosticCollector,
                null,
                translationFile
        );
    }

    private Optional<TranslationFile> importTranslationFile() throws IOException {
        if (Files.notExists(translationPath))
            return Optional.empty();
        try (var stream = Files.newInputStream(translationPath)) {
            return TranslationFileIO.importFile(stream);
        } catch (JsonParseException e) {
            throw new IOException("Invalid translation file " + translationPath + ": " + e.getMessage(), e);
        }
    }
}
