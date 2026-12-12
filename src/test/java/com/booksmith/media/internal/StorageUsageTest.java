package com.booksmith.media.internal;

import com.booksmith.common.alerts.SecurityIncident;
import com.booksmith.common.error.ApiException;
import com.booksmith.common.quota.StorageAllowance;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.util.unit.DataSize;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.S3Object;
import software.amazon.awssdk.services.s3.paginators.ListObjectsV2Iterable;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StorageUsageTest {

    private static final long MB = 1024 * 1024;

    private final UUID lia = UUID.randomUUID();
    private final S3Client s3 = mock(S3Client.class);
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    private final ValueOperations<String, String> values = mock(ValueOperations.class);
    @SuppressWarnings("unchecked")
    private final ObjectProvider<StorageAllowance> allowance = mock(ObjectProvider.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private StorageUsage usage;

    @BeforeEach
    void setUp() {
        when(redis.opsForValue()).thenReturn(values);
        when(allowance.getIfAvailable()).thenReturn(owner -> 100 * MB);
        usage = new StorageUsage(s3, new MediaProperties("b", "r", null, null, null, "https://media", DataSize.ofMegabytes(5)),
                redis, allowance, events);
    }

    @Test
    void videosAndQuarantineDoNotCountAndTheTotalIsKeptForTenMinutes() {
        ListObjectsV2Iterable pages = mock(ListObjectsV2Iterable.class);
        when(pages.contents()).thenReturn(() -> java.util.List.of(
                object("gallery", "jpg", 30 * MB), object("documents", "pdf", 10 * MB),
                object("videos", "mp4", 500 * MB), object("quarantine", "jpg", 5 * MB)).iterator());
        when(s3.listObjectsV2Paginator(any(ListObjectsV2Request.class))).thenReturn(pages);

        assertThat(usage.used(lia)).isEqualTo(40 * MB);
        verify(values).set("media:storage-used:" + lia, Long.toString(40 * MB), StorageUsage.CACHE);
    }

    @Test
    void passingThePlanSpaceIsRefusedWithTheSupportMessageAndTheTeamIsAlerted() {
        when(values.get(anyString())).thenReturn(Long.toString(99 * MB));

        assertThatCode(() -> usage.require(lia, MB, "GALLERY")).doesNotThrowAnyException();
        assertThatThrownBy(() -> usage.require(lia, MB + 1, "GALLERY"))
                .isInstanceOfSatisfying(ApiException.class, e -> {
                    assertThat(e.getCode()).isEqualTo("storage_full");
                    assertThat(e.getMessage()).isEqualTo("Você chegou ao limite de armazenamento da conta. "
                            + "Apague imagens que não usa ou fale com o suporte.");
                });
        verify(events).publishEvent(new SecurityIncident(SecurityIncident.Kind.STORAGE_FULL, "GALLERY"));
    }

    @Test
    void eachUploadAddsToTheKeptTotalAndADeletionRecountsIt() {
        when(redis.hasKey("media:storage-used:" + lia)).thenReturn(true);
        usage.added(lia, 2 * MB);
        verify(values).increment("media:storage-used:" + lia, 2 * MB);

        usage.removed(lia);
        verify(redis).delete("media:storage-used:" + lia);
    }

    @Test
    void withoutAPlanModuleNothingIsChecked() {
        when(allowance.getIfAvailable()).thenReturn(null);
        assertThatCode(() -> usage.require(lia, Long.MAX_VALUE, "PDF")).doesNotThrowAnyException();
        verify(s3, never()).listObjectsV2Paginator(any(ListObjectsV2Request.class));
        verify(values, never()).set(anyString(), anyString(), eq(Duration.ZERO));
    }

    private S3Object object(String type, String extension, long size) {
        return S3Object.builder().key("%s/%s/%s.%s".formatted(lia, type, UUID.randomUUID(), extension)).size(size).build();
    }
}
