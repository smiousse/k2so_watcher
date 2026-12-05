package com.k2so.watcher.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Icons for the services map. Two sources:
 * <ul>
 *   <li>built-in icons shipped in {@code static/icons/services/} (key {@code builtin/<file>})</li>
 *   <li>icons uploaded from the admin page, stored in {@code k2so.icons.dir} (key {@code custom/<file>})</li>
 * </ul>
 * Uploaded files are checked for type, size and content signature.
 */
@Service
public class ServiceIconCatalog {

    private static final Logger log = LoggerFactory.getLogger(ServiceIconCatalog.class);

    public static final String BUILTIN_PREFIX = "builtin/";
    public static final String CUSTOM_PREFIX = "custom/";
    public static final String FALLBACK_FILE = "generic.svg";
    public static final int MAX_BYTES = 256 * 1024;

    private static final String BUILTIN_LOCATION = "classpath:/static/icons/services/*";
    private static final Set<String> EXTENSIONS = Set.of("png", "svg", "ico", "webp");
    private static final Pattern SAFE_FILE = Pattern.compile("^[a-z0-9][a-z0-9-]{0,60}\\.(png|svg|ico|webp)$");

    private final Path customDir;
    private final SortedSet<String> builtinFiles;

    public ServiceIconCatalog(@Value("${k2so.icons.dir:./data/icons}") String customDir) {
        this.customDir = Paths.get(customDir).toAbsolutePath().normalize();
        this.builtinFiles = Collections.unmodifiableSortedSet(scanBuiltin());
    }

    public record IconOption(String key, String url, String label) {
    }

    public List<IconOption> list() {
        List<IconOption> options = new ArrayList<>();
        builtinFiles.forEach(f -> options.add(option(BUILTIN_PREFIX + f)));
        customFiles().forEach(f -> options.add(option(CUSTOM_PREFIX + f)));
        return options;
    }

    public boolean exists(String key) {
        if (key == null) {
            return false;
        }
        if (key.startsWith(BUILTIN_PREFIX)) {
            return builtinFiles.contains(key.substring(BUILTIN_PREFIX.length()));
        }
        if (key.startsWith(CUSTOM_PREFIX)) {
            return loadCustom(key.substring(CUSTOM_PREFIX.length())).isPresent();
        }
        return false;
    }

    /** Browser path of an icon; unknown keys resolve to the generic icon so the map never shows a broken image. */
    public String url(String key) {
        return "/icons/" + (exists(key) ? key : BUILTIN_PREFIX + FALLBACK_FILE);
    }

    public String store(MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Choose an icon file to upload");
        }
        if (file.getSize() > MAX_BYTES) {
            throw new IllegalArgumentException("Icon is too large: the limit is " + (MAX_BYTES / 1024) + " KB");
        }
        String original = Objects.requireNonNullElse(file.getOriginalFilename(), "icon");
        String extension = extension(original);
        if (!EXTENSIONS.contains(extension)) {
            throw new IllegalArgumentException("Icon must be a PNG, SVG, ICO or WEBP file");
        }
        byte[] bytes = file.getBytes();
        if (!signatureMatches(extension, bytes)) {
            throw new IllegalArgumentException("The file content is not a valid " + extension.toUpperCase() + " image");
        }
        Files.createDirectories(customDir);
        String base = baseName(original);
        for (int i = 1; i < 1000; i++) {
            String name = i == 1 ? base + "." + extension : base + "-" + i + "." + extension;
            try {
                // CREATE_NEW: two uploads with the same name can never overwrite each other
                Files.write(customDir.resolve(name), bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                log.info("Stored uploaded service icon {}", name);
                return CUSTOM_PREFIX + name;
            } catch (FileAlreadyExistsException e) {
                // try the next suffix
            }
        }
        throw new IllegalArgumentException("Too many icons named " + base + ": rename the file and try again");
    }

    /** Resolves an uploaded icon by file name, refusing anything that could escape the icon folder. */
    public Optional<Path> loadCustom(String fileName) {
        if (fileName == null || !SAFE_FILE.matcher(fileName).matches()) {
            return Optional.empty();
        }
        Path path = customDir.resolve(fileName).normalize();
        if (!path.startsWith(customDir) || !Files.isRegularFile(path)) {
            return Optional.empty();
        }
        return Optional.of(path);
    }

    private IconOption option(String key) {
        String file = key.substring(key.indexOf('/') + 1);
        String label = file.substring(0, file.lastIndexOf('.'));
        return new IconOption(key, "/icons/" + key, key.startsWith(CUSTOM_PREFIX) ? label + " (uploaded)" : label);
    }

    private List<String> customFiles() {
        if (!Files.isDirectory(customDir)) {
            return List.of();
        }
        try (Stream<Path> files = Files.list(customDir)) {
            return files.map(p -> p.getFileName().toString())
                    .filter(n -> SAFE_FILE.matcher(n).matches())
                    .sorted()
                    .toList();
        } catch (IOException e) {
            log.warn("Could not list uploaded icons in {}", customDir, e);
            return List.of();
        }
    }

    private static String baseName(String original) {
        String name = Paths.get(original).getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = (dot > 0 ? name.substring(0, dot) : name).toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-+|-+$)", "");
        if (base.length() > 50) {
            base = base.substring(0, 50);
        }
        return base.isEmpty() ? "icon" : base;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static boolean signatureMatches(String extension, byte[] b) {
        return switch (extension) {
            case "png" -> startsWith(b, 0x89, 'P', 'N', 'G');
            case "ico" -> startsWith(b, 0, 0, 1, 0) || startsWith(b, 0x89, 'P', 'N', 'G');
            case "webp" -> startsWith(b, 'R', 'I', 'F', 'F') && b.length > 11
                    && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
            case "svg" -> new String(b, StandardCharsets.UTF_8).contains("<svg");
            default -> false;
        };
    }

    private static boolean startsWith(byte[] bytes, int... prefix) {
        if (bytes.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((bytes[i] & 0xff) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static SortedSet<String> scanBuiltin() {
        SortedSet<String> files = new TreeSet<>();
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources(BUILTIN_LOCATION)) {
                String name = r.getFilename();
                if (name != null && EXTENSIONS.contains(extension(name))) {
                    files.add(name);
                }
            }
        } catch (IOException e) {
            log.warn("Could not list built-in service icons", e);
        }
        return files;
    }

}
