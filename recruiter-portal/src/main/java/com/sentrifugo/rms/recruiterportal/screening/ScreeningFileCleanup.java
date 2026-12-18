package com.sentrifugo.rms.recruiterportal.screening;

import com.sentrifugo.rms.common.service.FileStorageService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Collection;
import java.util.List;
import java.util.Objects;

/**
 * Deletes screening blobs in the background. Deletes are tied to the current transaction
 * so files are only removed once the DB change is final.
 */
@Slf4j
@Component
public class ScreeningFileCleanup {

    private final FileStorageService fileStorageService;
    /** Proxy of this bean so {@link #deleteAsync} really runs on the async executor. */
    private final ScreeningFileCleanup self;

    public ScreeningFileCleanup(FileStorageService fileStorageService, @Lazy ScreeningFileCleanup self) {
        this.fileStorageService = fileStorageService;
        this.self = self;
    }

    @Async
    public void deleteAsync(List<String> paths) {
        for (String path : paths) {
            try {
                fileStorageService.deleteQuietly(path);
            } catch (Exception e) {
                log.warn("Screening blob cleanup failed for {}: {}", path, e.getMessage());
            }
        }
    }

    /** Files no longer referenced once the transaction commits (replaced, removed, restarted, cancelled). */
    public void deleteAfterCommit(Collection<String> paths) {
        List<String> list = clean(paths);
        if (list.isEmpty()) {
            return;
        }
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            self.deleteAsync(list);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                self.deleteAsync(list);
            }
        });
    }

    /**
     * Files uploaded during a request that ends up failing are never referenced by a committed row,
     * so remove them in the background. The collection is read at completion time, so callers can
     * keep adding to it while storing files.
     */
    public void deleteOnRollback(Collection<String> paths) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    List<String> list = clean(paths);
                    if (!list.isEmpty()) {
                        self.deleteAsync(list);
                    }
                }
            }
        });
    }

    private static List<String> clean(Collection<String> paths) {
        if (paths == null) {
            return List.of();
        }
        return paths.stream().filter(Objects::nonNull).filter(p -> !p.isBlank()).distinct().toList();
    }
}
