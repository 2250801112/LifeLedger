package com.lifeledger.ledger.statement;

import io.minio.BucketExistsArgs;
import io.minio.GetObjectArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveObjectArgs;
import io.minio.errors.MinioException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.security.GeneralSecurityException;

@Component
@Profile("imports")
class ImportObjects {

    private final MinioClient client;
    private final String bucket;

    ImportObjects(MinioClient client, @Value("${lifeledger.imports.bucket}") String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    synchronized void ensureBucket() throws IOException, GeneralSecurityException, MinioException {
        if (!client.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
            client.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        }
    }

    void put(String key, MultipartFile file) {
        try (InputStream stream = file.getInputStream()) {
            ensureBucket();
            client.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
                    .stream(stream, file.getSize(), -1).contentType("text/csv").build());
        } catch (IOException | GeneralSecurityException | MinioException error) {
            throw new StorageFailure(error);
        }
    }

    byte[] read(String key) {
        try (InputStream stream = client.getObject(GetObjectArgs.builder().bucket(bucket).object(key).build())) {
            return stream.readAllBytes();
        } catch (IOException | GeneralSecurityException | MinioException error) {
            throw new StorageFailure(error);
        }
    }

    void delete(String key) {
        try {
            client.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
        } catch (IOException | GeneralSecurityException | MinioException error) {
            throw new StorageFailure(error);
        }
    }

    static class StorageFailure extends RuntimeException {
        StorageFailure(Exception cause) {
            super(cause);
        }
    }
}
