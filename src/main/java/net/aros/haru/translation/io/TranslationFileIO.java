package net.aros.haru.translation.io;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import com.google.gson.Strictness;
import net.aros.haru.parse.ParsedText;
import net.aros.haru.translation.Translation;
import net.aros.haru.translation.TranslationFile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

public class TranslationFileIO {
    private static final Gson GSON = new GsonBuilder()
            .setStrictness(Strictness.STRICT)
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .serializeNulls()
            .registerTypeAdapter(ParsedText.class, new ParsedText.Serializer())
            .registerTypeAdapter(ParsedText.class, new ParsedText.Deserializer())
            .registerTypeAdapter(Translation.class, new Translation.Serializer())
            .registerTypeAdapter(Translation.class, new Translation.Deserializer())
            .create();

    /** @throws JsonParseException if the stream is empty or contains invalid translation data */
    public static Optional<TranslationFile> importFile(InputStream inputStream) {
        var reader = new InputStreamReader(inputStream, StandardCharsets.UTF_8.newDecoder());
        TranslationFile file = GSON.fromJson(reader, TranslationFile.class);
        if (file == null) throw new JsonParseException("Expected a translation file");
        return Optional.of(file);
    }

    public static void exportFile(TranslationFile file, OutputStream outputStream) throws IOException {
        String text = GSON.toJson(file);
        var writer = new OutputStreamWriter(outputStream, StandardCharsets.UTF_8);
        writer.write(text);
        writer.flush();
    }
}
