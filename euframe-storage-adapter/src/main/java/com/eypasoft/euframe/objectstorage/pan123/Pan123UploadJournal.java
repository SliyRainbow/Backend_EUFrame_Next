package com.eypasoft.euframe.objectstorage.pan123;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Local journal of remote 123 云盘 uploads that may outlive this process.
 *
 * <p>An entry is written as soon as the platform hands out a preupload ID, and again once the file has an ID: it
 * lets a later {@code completeUpload} resume, and lets recovery trash files nobody registered. Entries are JSON files
 * under one directory: {@code staging-<stagingId>.json} from the preupload on, plus {@code file-<fileId>.json} once
 * the file exists. Registering the file in the database makes both obsolete.</p>
 */
final class Pan123UploadJournal {

    private static final Logger log = LoggerFactory.getLogger(Pan123UploadJournal.class);
    /** Younger uploads may still be finishing in another worker. */
    private static final Duration RECOVERY_DELAY = Duration.ofMinutes(30);
    private static final int RECOVERY_BATCH = 100;

    private final Path root;
    private final ObjectMapper objectMapper;

    Pan123UploadJournal(Path root, ObjectMapper objectMapper) {
        this.root = root;
        this.objectMapper = objectMapper;
    }

    Optional<Entry> forStaging(String stagingId) throws IOException {
        Path journal = stagingJournal(stagingId);
        if (!Files.exists(journal)) return Optional.empty();
        return Optional.of(objectMapper.readValue(journal.toFile(), Entry.class));
    }

    /** The platform handed out a preupload: from now on a crash leaves something remote to clean up. */
    void recordPreupload(Entry entry) throws IOException {
        Files.createDirectories(root);
        Path target = stagingJournal(entry.stagingId());
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
        objectMapper.writeValue(temporary.toFile(), entry);
        try {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** The upload became a file: keep it findable by its file ID until the database registers it. */
    void recordFile(String stagingId, String preuploadId, long fileId) throws IOException {
        recordPreupload(new Entry(stagingId, preuploadId, fileId, Instant.now()));
        Files.copy(stagingJournal(stagingId), fileJournal(fileId), StandardCopyOption.REPLACE_EXISTING);
    }

    /** The database registered the file: nothing is left to recover. */
    void forgetFile(long fileId) throws IOException {
        Path journal = fileJournal(fileId);
        if (!Files.exists(journal)) return;
        Entry entry = objectMapper.readValue(journal.toFile(), Entry.class);
        Files.deleteIfExists(stagingJournal(entry.stagingId()));
        Files.deleteIfExists(journal);
    }

    void forgetStaging(String stagingId) throws IOException {
        Files.deleteIfExists(stagingJournal(stagingId));
    }

    void forgetFileQuietly(long fileId) {
        deleteQuietly(fileJournal(fileId));
    }

    /** Up to one batch of entries old enough that no worker can still be finishing them. */
    List<Pending> dueForRecovery() {
        if (!Files.isDirectory(root)) return List.of();
        List<Path> journals;
        try (Stream<Path> files = Files.list(root)) {
            journals = files.filter(path -> path.getFileName().toString().endsWith(".json")).limit(RECOVERY_BATCH).toList();
        } catch (IOException failure) {
            log.warn("Unable to scan 123Pan orphan upload journal", failure);
            return List.of();
        }
        List<Pending> due = new ArrayList<>();
        Instant cutoff = Instant.now().minus(RECOVERY_DELAY);
        for (Path journal : journals) {
            try {
                Entry entry = objectMapper.readValue(journal.toFile(), Entry.class);
                if (!entry.createdAt().isAfter(cutoff)) due.add(new Pending(journal, entry));
            } catch (IOException unreadable) {
                log.warn("Unable to read 123Pan orphan journal {}", journal.getFileName(), unreadable);
            }
        }
        return due;
    }

    /** Recovery settled this upload (the file was trashed, or turned out to be registered). */
    void forgetRecovered(Pending pending, long fileId) {
        deleteQuietly(pending.path());
        deleteQuietly(fileJournal(fileId));
        deleteQuietly(stagingJournal(pending.entry().stagingId()));
    }

    private Path stagingJournal(String stagingId) {
        return root.resolve("staging-" + stagingId + ".json");
    }

    private Path fileJournal(long fileId) {
        return root.resolve("file-" + fileId + ".json");
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            log.warn("Unable to delete 123Pan orphan journal {}", path.getFileName());
        }
    }

    /**
     * One remote upload. {@code stagingId} is the provider upload ID of the session; {@code sliceSize} and
     * {@code servers} let an interrupted upload send its slices again.
     */
    record Entry(String stagingId, String preuploadId, Long fileId, Instant createdAt, long sliceSize, List<String> servers) {
        Entry {
            servers = servers == null ? List.of() : List.copyOf(servers);
        }

        Entry(String stagingId, String preuploadId, Long fileId, Instant createdAt) {
            this(stagingId, preuploadId, fileId, createdAt, 0, List.of());
        }
    }

    record Pending(Path path, Entry entry) {
    }
}
