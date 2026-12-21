package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.exception.MemeStorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class S3MemeStorageServiceImplTest {

    @Mock
    private S3Client s3Client;

    private S3MemeStorageServiceImpl storageService;

    @BeforeEach
    void setUp() {
        S3StorageProperties properties = new S3StorageProperties(
            "http://localhost:9000",
            "us-east-1",
            "memes",
            "minioadmin",
            "minioadmin",
            true
        );
        storageService = new S3MemeStorageServiceImpl(s3Client, properties);
    }

    @Test
    void ensureBucketExistsCreatesBucketWhenMissing() {
        when(s3Client.headBucket(any(HeadBucketRequest.class)))
            .thenThrow(NoSuchBucketException.builder().message("not found").build());

        storageService.ensureBucketExists();

        ArgumentCaptor<CreateBucketRequest> captor = ArgumentCaptor.forClass(CreateBucketRequest.class);
        verify(s3Client).createBucket(captor.capture());
        assertThat(captor.getValue().bucket()).isEqualTo("memes");
    }

    @Test
    void saveBase64UploadsObjectToS3() {
        byte[] payload = "meme-bytes".getBytes(StandardCharsets.UTF_8);
        String encoded = Base64.getEncoder().encodeToString(payload);

        var stored = storageService.saveBase64(encoded, "image/png");

        ArgumentCaptor<PutObjectRequest> requestCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(requestCaptor.capture(), any(RequestBody.class));
        assertThat(requestCaptor.getValue().bucket()).isEqualTo("memes");
        assertThat(requestCaptor.getValue().contentType()).isEqualTo("image/png");
        assertThat(stored.relativePath()).endsWith(".png");
        assertThat(stored.sizeBytes()).isEqualTo(payload.length);
    }

    @Test
    void loadAsResourceReadsFromS3() throws Exception {
        byte[] payload = "image-data".getBytes(StandardCharsets.UTF_8);
        ResponseInputStream<GetObjectResponse> responseStream = new ResponseInputStream<>(
            GetObjectResponse.builder().build(),
            AbortableInputStream.create(new ByteArrayInputStream(payload))
        );
        when(s3Client.getObject(any(GetObjectRequest.class))).thenReturn(responseStream);

        var resource = storageService.loadAsResource("abc.webp");

        assertThat(resource.getInputStream().readAllBytes()).isEqualTo(payload);
    }

    @Test
    void loadAsResourceThrowsWhenKeyMissing() {
        when(s3Client.getObject(any(GetObjectRequest.class)))
            .thenThrow(NoSuchKeyException.builder().message("missing").build());

        assertThatThrownBy(() -> storageService.loadAsResource("missing.webp"))
            .isInstanceOf(MemeStorageException.class)
            .hasMessageContaining("missing.webp");
    }

    @Test
    void saveBytesRejectsUnsupportedContentTypes() {
        byte[] payload = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> storageService.saveBytes(payload, "text/html"))
            .isInstanceOf(MemeStorageException.class)
            .hasMessageContaining("Unsupported image content type");
        assertThatThrownBy(() -> storageService.saveBytes(payload, "image/svg+xml"))
            .isInstanceOf(MemeStorageException.class)
            .hasMessageContaining("Unsupported image content type");
    }

    @Test
    void saveBase64RejectsOversizedPayload() {
        String oversized = "A".repeat(MemeStorageSupport.MAX_BASE64_LENGTH + 4);

        assertThatThrownBy(() -> storageService.saveBase64(oversized, "image/png"))
            .isInstanceOf(MemeStorageException.class)
            .hasMessageContaining("maximum allowed size");
    }
}
