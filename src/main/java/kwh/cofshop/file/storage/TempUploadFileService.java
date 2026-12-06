package kwh.cofshop.file.storage;

import kwh.cofshop.global.annotation.DistributedLock;
import kwh.cofshop.global.retry.ScheduledRetryPolicy;
import kwh.cofshop.global.retry.ScheduledRetryService;
import kwh.cofshop.global.retry.ScheduledRetryTask;
import kwh.cofshop.file.dto.response.TempFileUploadResponseDto;
import kwh.cofshop.global.exception.BadRequestException;
import kwh.cofshop.global.exception.ForbiddenRequestException;
import kwh.cofshop.global.exception.errorcodes.BadRequestErrorCode;
import kwh.cofshop.global.exception.errorcodes.ForbiddenErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class TempUploadFileService {

    private final FileStore fileStore;
    private final TempUploadFileRepository tempUploadFileRepository;
    private final ScheduledRetryService scheduledRetryService;
    private final ScheduledRetryPolicy scheduledRetryPolicy;

    @Value("${file.temp.ttl-minutes:180}")
    private long ttlMinutes;

    @Value("${file.temp.cleanup.batch-size:100}")
    private int cleanupBatchSize;

    @Transactional
    public List<TempFileUploadResponseDto> uploadTempFiles(Long memberId, List<MultipartFile> multipartFiles) throws IOException {
        if (memberId == null || CollectionUtils.isEmpty(multipartFiles)) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }
        if (multipartFiles.stream().anyMatch(MultipartFile::isEmpty)) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }

        List<UploadFile> uploadFiles = fileStore.storeFiles(multipartFiles);
        LocalDateTime expiresAt = LocalDateTime.now().plusMinutes(ttlMinutes);

        List<TempUploadFile> tempFiles = uploadFiles.stream()
                .map(uploadFile -> TempUploadFile.builder()
                        .ownerId(memberId)
                        .uploadFileName(uploadFile.getUploadFileName())
                        .storeFileName(uploadFile.getStoreFileName())
                        .expiresAt(expiresAt)
                        .build())
                .toList();

        try {
            List<TempUploadFile> savedFiles = tempUploadFileRepository.saveAll(tempFiles);
            return savedFiles.stream()
                    .map(file -> new TempFileUploadResponseDto(
                            file.getId(),
                            file.getUploadFileName(),
                            fileStore.getImageUrl(file.getStoreFileName()),
                            file.getExpiresAt()
                    ))
                    .toList();
        } catch (RuntimeException e) {
            cleanupStoredFiles(uploadFiles.stream().map(UploadFile::getStoreFileName).toList());
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public List<UploadFile> resolveOwnedTempFiles(Long memberId, List<Long> tempFileIds) {
        validateTempFileIds(tempFileIds);

        LocalDateTime now = LocalDateTime.now();
        List<TempUploadFile> tempFiles = tempUploadFileRepository.findAllByIdIn(tempFileIds);
        if (tempFiles.size() != tempFileIds.size()) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }

        Map<Long, TempUploadFile> fileMap = tempFiles.stream()
                .collect(Collectors.toMap(TempUploadFile::getId, Function.identity()));

        List<UploadFile> uploadFiles = new ArrayList<>();
        for (Long tempFileId : tempFileIds) {
            TempUploadFile tempFile = fileMap.get(tempFileId);
            if (tempFile == null) {
                throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
            }
            if (!tempFile.isOwnedBy(memberId)) {
                throw new ForbiddenRequestException(ForbiddenErrorCode.MEMBER_UNAUTHORIZED);
            }
            if (tempFile.isExpired(now)) {
                throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
            }
            uploadFiles.add(new UploadFile(tempFile.getUploadFileName(), tempFile.getStoreFileName()));
        }
        return uploadFiles;
    }

    @Transactional
    public void consumeOwnedTempFiles(Long memberId, List<Long> tempFileIds) {
        validateTempFileIds(tempFileIds);
        List<TempUploadFile> tempFiles = tempUploadFileRepository.findAllByIdIn(tempFileIds);
        if (tempFiles.size() != tempFileIds.size()) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }
        if (tempFiles.stream().anyMatch(file -> !file.isOwnedBy(memberId))) {
            throw new ForbiddenRequestException(ForbiddenErrorCode.MEMBER_UNAUTHORIZED);
        }
        tempUploadFileRepository.deleteAllInBatch(tempFiles);
    }

    @Transactional
    public void deleteOwnedTempFile(Long memberId, Long tempFileId) {
        TempUploadFile tempFile = tempUploadFileRepository.findByIdAndOwnerId(tempFileId, memberId)
                .orElseThrow(() -> new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE));

        fileStore.deleteFile(tempFile.getStoreFileName());
        tempUploadFileRepository.delete(tempFile);
    }

    /**
     * 파일마다 저장소 삭제 후 추적 행을 지운다. 한 파일의 실패가 다른 파일 정리를 롤백하지 않도록
     * 배치 전체를 하나의 트랜잭션으로 묶지 않는다. 실패한 파일은 다음 시도 시각까지 조회에서 빠진다.
     */
    @DistributedLock(keyName = "'file:temp-cleanup:scheduler'", waitTime = 0, skipIfLocked = true)
    @Scheduled(fixedDelayString = "${file.temp.cleanup.fixed-delay-ms:600000}")
    public void cleanupExpiredTempFiles() {
        LocalDateTime now = LocalDateTime.now();
        List<TempUploadFile> expiredFiles = tempUploadFileRepository.findCleanupTargets(
                now,
                ScheduledRetryTask.TEMP_FILE_CLEANUP,
                scheduledRetryPolicy.maxAttempts(),
                PageRequest.of(0, Math.max(cleanupBatchSize, 1))
        );

        for (TempUploadFile expiredFile : expiredFiles) {
            try {
                fileStore.deleteFile(expiredFile.getStoreFileName());
            } catch (RuntimeException e) {
                log.warn("만료 임시파일 삭제 실패 - storeFileName={}", expiredFile.getStoreFileName(), e);
                recordCleanupFailure(expiredFile.getId(), e);
                continue;
            }
            // 저장소 삭제가 끝난 뒤에만 추적 기록을 지운다. 여기서 실패하면 다음 실행이 같은 파일을 다시 지운다
            try {
                tempUploadFileRepository.deleteById(expiredFile.getId());
                scheduledRetryService.clear(ScheduledRetryTask.TEMP_FILE_CLEANUP, expiredFile.getId());
            } catch (RuntimeException e) {
                log.warn("만료 임시파일 기록 정리 실패 - tempFileId={}", expiredFile.getId(), e);
            }
        }
    }

    private void recordCleanupFailure(Long tempFileId, RuntimeException cause) {
        try {
            scheduledRetryService.recordFailure(ScheduledRetryTask.TEMP_FILE_CLEANUP, tempFileId, cause);
        } catch (RuntimeException e) {
            log.error("만료 임시파일 실패 기록 저장 실패 - tempFileId={}", tempFileId, e);
        }
    }

    private void validateTempFileIds(List<Long> tempFileIds) {
        if (CollectionUtils.isEmpty(tempFileIds) || tempFileIds.stream().anyMatch(id -> id == null || id <= 0)) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }
        if (new LinkedHashSet<>(tempFileIds).size() != tempFileIds.size()) {
            throw new BadRequestException(BadRequestErrorCode.INPUT_INVALID_VALUE);
        }
    }

    private void cleanupStoredFiles(List<String> storeFileNames) {
        for (String storeFileName : storeFileNames) {
            try {
                fileStore.deleteFile(storeFileName);
            } catch (RuntimeException e) {
                log.warn("보상 삭제 실패 - storeFileName={}", storeFileName, e);
            }
        }
    }
}
