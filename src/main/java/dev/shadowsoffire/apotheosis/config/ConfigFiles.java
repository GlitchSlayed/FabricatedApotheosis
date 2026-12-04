package dev.shadowsoffire.apotheosis.config;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

final class ConfigFiles {
    private ConfigFiles() {}

    static Path backup(Path file, String suffix) throws IOException {
        for (int n = 0; ; n++) {
            Path candidate = file.resolveSibling(file.getFileName() + suffix + (n == 0 ? "" : "." + n));
            try {
                Files.copy(file, candidate);
            } catch (FileAlreadyExistsException existing) {
                continue;
            }
            try (FileChannel copy = FileChannel.open(candidate, StandardOpenOption.WRITE)) {
                copy.force(true);
            }
            return candidate;
        }
    }

    static void write(Path file, String content) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, file.getFileName().toString(), ".tmp");
        try {
            try (FileChannel out = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                ByteBuffer buffer = StandardCharsets.UTF_8.encode(content);
                while (buffer.hasRemaining()) out.write(buffer);
                out.force(true);
            }
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                // A provider may remove the destination before a non-atomic replacement completes.
                if (Files.exists(file)) backup(file, ".previous");
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
