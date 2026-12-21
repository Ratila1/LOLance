package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.exception.MemeStorageException;
import com.lolance.memeservice.service.MemeStorageService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.util.UUID;

@Slf4j
@Service
@ConditionalOnProperty(name = "meme.storage.type", havingValue = "s3")
public class S3MemeStorageServiceImpl implements MemeStorageService {

    private final S3Client s3Client;
    private final String bucket;

    public S3MemeStorageServiceImpl(S3Client s3Client, S3StorageProperties properties) {
        this.s3Client = s3Client;
        this.bucket = properties.bucket();
    }

    @PostConstruct
    void ensureBucketExists() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException ex) {
            createBucket();
        } catch (S3Exception ex) {
            if (ex.statusCode() == 404) {
                createBucket();
            } else {
                throw new MemeStorageException("Failed to verify S3 bucket: " + bucket, ex);
            }
        }
    }

    private void createBucket() {
        try {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
            log.info("Created S3 bucket '{}'", bucket);
        } catch (S3Exception ex) {
            throw new MemeStorageException("Failed to create S3 bucket: " + bucket, ex);
        }
    }

    @Override
    public StoredImage saveBase64(String base64Content, String contentType) {
        return saveBytes(MemeStorageSupport.decodeBase64(base64Content), contentType);
    }

    @Override
    public StoredImage saveBytes(byte[] bytes, String contentType) {
        String normalizedContentType = MemeStorageSupport.normalizeContentType(contentType);
        String key = UUID.randomUUID() + MemeStorageSupport.resolveExtension(normalizedContentType);
        try {
            PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key)
                .contentType(normalizedContentType)
                .contentLength((long) bytes.length)
                .build();
            s3Client.putObject(request, RequestBody.fromBytes(bytes));
            return new StoredImage(key, bytes.length);
        } catch (S3Exception ex) {
            throw new MemeStorageException("Failed to store meme image in S3: " + key, ex);
        }
    }

    @Override
    public Resource loadAsResource(String relativePath) {
        try {
            GetObjectRequest request = GetObjectRequest.builder()
                .bucket(bucket)
                .key(relativePath)
                .build();
            ResponseInputStream<GetObjectResponse> stream = s3Client.getObject(request);
            return new InputStreamResource(stream);
        } catch (NoSuchKeyException ex) {
            throw new MemeStorageException("Meme image not found in S3: " + relativePath, ex);
        } catch (S3Exception ex) {
            throw new MemeStorageException("Failed to load meme image from S3: " + relativePath, ex);
        }
    }

    @Override
    public void deleteQuietly(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return;
        }
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(bucket)
                .key(relativePath)
                .build());
        } catch (S3Exception ex) {
            log.warn("Failed to delete orphaned meme image from S3 {}: {}", relativePath, ex.getMessage());
        }
    }
}
