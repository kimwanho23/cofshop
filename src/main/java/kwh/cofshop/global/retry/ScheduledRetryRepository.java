package kwh.cofshop.global.retry;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ScheduledRetryRepository extends JpaRepository<ScheduledRetry, ScheduledRetry.Key> {

    @Modifying
    @Query("DELETE FROM ScheduledRetry r WHERE r.taskType = :taskType AND r.targetId = :targetId")
    int deleteByKey(@Param("taskType") ScheduledRetryTask taskType, @Param("targetId") Long targetId);

    long countByTaskTypeAndFailureCountGreaterThanEqual(ScheduledRetryTask taskType, int failureCount);
}
