package kwh.cofshop.file.storage;

import kwh.cofshop.global.retry.ScheduledRetryTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface TempUploadFileRepository extends JpaRepository<TempUploadFile, Long> {

    List<TempUploadFile> findAllByIdIn(List<Long> ids);

    Optional<TempUploadFile> findByIdAndOwnerId(Long id, Long ownerId);

    // 저장소 삭제에 실패한 파일은 다음 시도 시각이 지났고 한도 전인 경우만 다시 고른다
    @Query("""
            SELECT f
            FROM TempUploadFile f
            WHERE f.expiresAt < :now
              AND NOT EXISTS (
                  SELECT 1 FROM ScheduledRetry r
                  WHERE r.taskType = :retryTask
                    AND r.targetId = f.id
                    AND (r.nextRetryAt > :now OR r.failureCount >= :maxAttempts)
              )
            ORDER BY f.expiresAt ASC
            """)
    List<TempUploadFile> findCleanupTargets(@Param("now") LocalDateTime now,
                                            @Param("retryTask") ScheduledRetryTask retryTask,
                                            @Param("maxAttempts") int maxAttempts,
                                            Pageable pageable);
}
