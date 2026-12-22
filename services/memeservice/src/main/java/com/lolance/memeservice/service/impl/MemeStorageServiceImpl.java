package com.lolance.memeservice.service.impl;

import com.lolance.memeservice.exception.MemeStorageException;
import com.lolance.memeservice.service.MemeStorageService;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

@Slf4j
@Service
@ConditionalOnProperty(name = "meme.storage.type", havingValue = "local", matchIfMissing = true)
public class MemeStorageServiceImpl implements MemeStorageService {

    private final Path rootPath;

    public MemeStorageServiceImpl(@Value("${meme.storage.base-path:./data/memes}") String basePath) {
        this.rootPath = Path.of(basePath).toAbsolutePath().normalize();
    }

    @PostConstruct
    void initDirectory() {
        try {
            Files.createDirectories(rootPath);
        } catch (IOException ex) {
            throw new MemeStorageException("Cannot initialize meme storage directory: " + rootPath, ex);
        }
    }

    @Override
    public StoredImage saveBase64(String base64Content, String contentType) {
        return saveBytes(MemeStorageSupport.decodeBase64(base64Content), contentType);
    }

    @Override
    public StoredImage saveBytes(byte[] bytes, String contentType) {
        String extension = MemeStorageSupport.resolveExtension(contentType);
        String filename = UUID.randomUUID() + extension;
        Path target = resolveSafePath(filename);

        try {
            Files.write(target, bytes);
            return new StoredImage(filename, bytes.length);
        } catch (IOException ex) {
            throw new MemeStorageException("Failed to store meme image: " + filename, ex);
        }
    }

    @Override
    public Resource loadAsResource(String relativePath) {
        Path file = resolveSafePath(relativePath);
        try {
            Resource resource = new UrlResource(file.toUri());
            if (!resource.exists() || !resource.isReadable()) {
                throw new MemeStorageException("Meme image not found or unreadable: " + relativePath);
            }
            return resource;
        } catch (MalformedURLException ex) {
            throw new MemeStorageException("Invalid meme image path: " + relativePath, ex);
        }
    }

    @Override
    public void deleteQuietly(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) {
            return;
        }
        try {
            Files.deleteIfExists(resolveSafePath(relativePath));
        } catch (IOException | MemeStorageException ex) {
            log.warn("Failed to delete orphaned meme image {}: {}", relativePath, ex.getMessage());
        }
    }

    private Path resolveSafePath(String relativePath) {
        Path resolved = rootPath.resolve(relativePath).normalize();
        if (!resolved.startsWith(rootPath)) {
            throw new MemeStorageException("Illegal storage path outside root directory");
        }
        return resolved;
    }
}
