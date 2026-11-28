package com.maganati.reglet.mcp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * The directories the server may read and write (ADR-0045): the {@code --root} arguments, or the working directory. Every
 * path a tool gets is resolved against the first root, made absolute, and must lie inside a root after following symbolic
 * links, so that neither {@code ..} nor a link leads out.
 */
public final class PathPolicy {
    private static final boolean IGNORE_CASE = isCaseInsensitiveOs();

    private final List<Path> roots;

    /**
     * Creates the policy for the given roots (at least one).
     *
     * @throws IllegalArgumentException there is no root or a root does not exist
     */
    public PathPolicy(List<String> roots) {
        List<Path> list = new ArrayList<>();
        for (String root : roots) {
            Path real = real(Path.of(root).toAbsolutePath().normalize());
            if (!list.contains(real)) {
                list.add(real);
            }
        }
        if (list.isEmpty()) {
            throw new IllegalArgumentException("The server needs at least one root directory.");
        }
        for (Path root : list) {
            if (!Files.isDirectory(root)) {
                throw new IllegalArgumentException("The root directory '" + root + "' does not exist.");
            }
        }
        this.roots = Collections.unmodifiableList(list);
    }

    /** The allowed directories, for the server's description. */
    public List<Path> roots() {
        return roots;
    }

    /** A file to read: it must exist inside a root. */
    public Path existing(String path) {
        Path full = resolve(path);
        if (!Files.isRegularFile(full)) {
            throw new McpException("The file '" + path + "' does not exist.");
        }
        return full;
    }

    /** A file to write: its folder must exist inside a root; an existing file is replaced only when allowed. */
    public Path writable(String path, boolean overwrite) {
        Path full = resolve(path);
        if (Files.isDirectory(full)) {
            throw new McpException("'" + path + "' is a directory.");
        }
        if (Files.exists(full) && !overwrite) {
            throw new McpException("'" + path + "' exists; pass overwrite: true to replace it.");
        }
        Path folder = full.getParent();
        if (folder == null || !Files.isDirectory(folder)) {
            throw new McpException("The folder of '" + path + "' does not exist.");
        }
        return full;
    }

    private Path resolve(String path) {
        if (path == null || path.isBlank()) {
            throw new McpException("A path is required.");
        }
        Path full;
        try {
            full = roots.get(0).resolve(path).normalize();
        } catch (InvalidPathException exception) {
            throw new McpException("'" + path + "' is not a valid path.");
        }
        // The file and every folder above it are followed through links before the check, a link whose target does not
        // exist yet included (writing to it would create the target).
        Path real = real(full);
        if (roots.stream().noneMatch(root -> isInside(real, root))) {
            throw new McpException("'" + path + "' is outside the directories this server may use (" + String.join(", ", roots.stream().map(Path::toString).toList()) + ").");
        }
        return real;
    }

    /** The final target of a path whose parts may be symbolic links (missing parts stay as they are). */
    private static Path real(Path path) {
        Path parent = path.getParent();
        Path current = parent == null ? path : real(parent).resolve(path.getFileName());
        try {
            for (int hops = 0; hops < 40 && Files.isSymbolicLink(current); hops++) {
                current = current.resolveSibling(Files.readSymbolicLink(current)).normalize();
            }
        } catch (IOException | UnsupportedOperationException exception) {
            // A link that cannot be resolved is checked as written.
        }
        return current;
    }

    private static boolean isInside(Path path, Path root) {
        String text = path.toString();
        String base = root.toString();
        if (IGNORE_CASE) {
            text = text.toLowerCase(Locale.ROOT);
            base = base.toLowerCase(Locale.ROOT);
        }
        String separator = root.getFileSystem().getSeparator();
        return text.equals(base) || text.startsWith(base.endsWith(separator) ? base : base + separator);
    }

    private static boolean isCaseInsensitiveOs() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        return os.startsWith("windows") || os.startsWith("mac");
    }
}
