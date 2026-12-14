package main.com.pyratron.pugmatt.bedrockconnect.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import main.com.pyratron.pugmatt.bedrockconnect.BedrockConnect;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.stream.Stream;

public class Language {
    public final String DEFAULT_PATH = "language.json";

    // Bundled translations, one file per language: lang/language_<LanguageCode>.json, where the
    // code is the one the client reports at login (e.g. "ja_JP"). They are all read once at
    // startup, so nothing the client sends is ever turned into a resource path.
    private static final String TRANSLATION_DIR = "lang";
    private static final String TRANSLATION_PREFIX = "language_";
    private static final String TRANSLATION_SUFFIX = ".json";

    // The language the player whose packet is currently being handled declared at login.
    // Set at the top of every PacketHandler.handle(...) entry point (and before any
    // disconnect/kick triggered off the Netty thread, e.g. Server's inactivity timer) so
    // getWording() below picks the right translation without threading a parameter through
    // every UIForms/UIComponents call site.
    private static final ThreadLocal<String> CURRENT_LANGUAGE = ThreadLocal.withInitial(() -> "en_US");

    public static void setCurrentLanguage(String languageCode) {
        CURRENT_LANGUAGE.set(languageCode == null ? "en_US" : languageCode);
    }

    // Default wording, with any operator-provided languageFile merged over it.
    private Map<String, Map<String, String>> elements;

    // Bundled translations keyed by lower-cased language code, each one a copy of elements with
    // the file's wording merged on top. Built once in the constructor and read-only after that.
    private final Map<String, Map<String, Map<String, String>>> translations = new HashMap<>();

    public Language(String languageFile) {
        try {
            // Load default language elements
            elements = readElements(loadResource(DEFAULT_PATH));

            // If a custom language file is defined, overwrite any default wording elements with the ones that exist in this file
            if(languageFile != null) {
                elements = mergeOver(elements, loadCustom(languageFile));

                BedrockConnect.logger.info("Loaded custom language elements");
                BedrockConnect.logger.debug("Language data: " + elements.toString());
            }

            loadTranslations();
        } catch (Exception e) {
            BedrockConnect.logger.error("Error loading language file", e);
            System.exit(1);
        }
    }

    private Map<String, Object> loadResource(String path) throws IOException {
        try (InputStream stream = BedrockConnect.class.getClassLoader().getResourceAsStream(path)) {
            if (stream == null) throw new IOException("Missing bundled language resource: " + path);

            return readJson(stream);
        }
    }

    private Map<String, Object> loadCustom(String file) throws IOException {
        try (InputStream stream = new FileInputStream(file)) {
            return readJson(stream);
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> readJson(InputStream stream) throws IOException {
        return new ObjectMapper().readValue(stream, Map.class);
    }

    // Reads every bundled translation once, keyed by lower-cased code ("ja_JP" -> "ja_jp").
    private void loadTranslations() throws IOException {
        for (String path : listTranslations()) {
            String fileName = path.substring(path.lastIndexOf('/') + 1);
            String code = fileName.substring(TRANSLATION_PREFIX.length(), fileName.length() - TRANSLATION_SUFFIX.length());

            try (InputStream stream = BedrockConnect.class.getClassLoader().getResourceAsStream(path)) {
                if (stream == null) continue;

                translations.put(code.toLowerCase(), mergeOver(elements, readJson(stream)));
                BedrockConnect.logger.info("Loaded bundled language elements: " + code);
            }
        }
    }

    // The classpath has no "list a directory" call, so walk whichever lang/ we were loaded from:
    // the jar in production, the classes directory in tests and IDEs.
    private List<String> listTranslations() throws IOException {
        List<String> found = new ArrayList<>();
        Enumeration<URL> directories = BedrockConnect.class.getClassLoader().getResources(TRANSLATION_DIR);

        while (directories.hasMoreElements()) {
            URL directory = directories.nextElement();

            if ("jar".equals(directory.getProtocol())) {
                JarURLConnection connection = (JarURLConnection) directory.openConnection();
                try (JarFile jar = connection.getJarFile()) {
                    Enumeration<JarEntry> entries = jar.entries();
                    while (entries.hasMoreElements()) {
                        String name = entries.nextElement().getName();
                        if (isTranslation(name)) found.add(name);
                    }
                }
            } else if ("file".equals(directory.getProtocol())) {
                try (Stream<Path> files = Files.list(Paths.get(directory.toURI()))) {
                    files.map(file -> TRANSLATION_DIR + "/" + file.getFileName())
                            .filter(this::isTranslation)
                            .forEach(found::add);
                } catch (URISyntaxException e) {
                    throw new IOException("Bad classpath entry for " + TRANSLATION_DIR, e);
                }
            }
        }

        return found;
    }

    private boolean isTranslation(String path) {
        if (!path.startsWith(TRANSLATION_DIR + "/") || !path.endsWith(TRANSLATION_SUFFIX)) return false;

        String name = path.substring(path.lastIndexOf('/') + 1);
        return name.startsWith(TRANSLATION_PREFIX) && name.length() > TRANSLATION_PREFIX.length() + TRANSLATION_SUFFIX.length();
    }

    // Copies base, then overlays every section and wording the given file defines. Sections the
    // base doesn't know about are ignored and wordings the file omits keep the base text, so a
    // partial translation falls back to the default wording instead of showing "N/A".
    private Map<String, Map<String, String>> mergeOver(Map<String, Map<String, String>> base, Map<String, Object> over) {
        Map<String, Map<String, String>> merged = new HashMap<>();
        for (Map.Entry<String, Map<String, String>> section : base.entrySet()) {
            merged.put(section.getKey(), new HashMap<>(section.getValue()));
        }

        for (Map.Entry<String, Map<String, String>> section : readElements(over).entrySet()) {
            Map<String, String> target = merged.get(section.getKey());
            if (target == null) continue;

            target.putAll(section.getValue());
        }

        return merged;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Map<String, String>> readElements(Map<String, Object> lang) {
        Map<String, Map<String, String>> parsed = new HashMap<>();
        for (Map.Entry<String, Object> section : lang.entrySet()) {
            if (!(section.getValue() instanceof Map)) continue;

            Map<String, String> wording = new HashMap<>();
            for (Map.Entry<String, Object> element : ((Map<String, Object>) section.getValue()).entrySet()) {
                if (element.getValue() == null) continue;
                wording.put(element.getKey(), element.getValue().toString());
            }
            parsed.put(section.getKey(), wording);
        }

        return parsed;
    }

    // "ja_JP" -> the bundled ja_JP translation, else its base language ("ja"), else the default
    // wording. Only a map lookup: the client's string never reaches the filesystem or the classpath.
    private Map<String, Map<String, String>> translationFor(String languageCode) {
        if (languageCode == null) return elements;

        String code = languageCode.toLowerCase().replace('-', '_');

        Map<String, Map<String, String>> found = translations.get(code);
        if (found != null) return found;

        int separator = code.indexOf('_');
        if (separator > 0) {
            found = translations.get(code.substring(0, separator));
            if (found != null) return found;
        }

        return elements;
    }

    public String getWording(String rootKey, String key) {
        Map<String, Map<String, String>> source = translationFor(CURRENT_LANGUAGE.get());

        return source.containsKey(rootKey) && source.get(rootKey).containsKey(key) ? source.get(rootKey).get(key).toString() : "N/A";
    }
}
