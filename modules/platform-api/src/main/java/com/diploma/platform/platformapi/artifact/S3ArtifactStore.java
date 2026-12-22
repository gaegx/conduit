package com.diploma.platform.platformapi.artifact;

import java.net.URI;
import java.util.UUID;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "s3")
public class S3ArtifactStore implements ArtifactStore {

    private final ArtifactProperties properties;
    private final S3Client s3Client;

    public S3ArtifactStore(ArtifactProperties properties) {
        this.properties = properties;
        this.s3Client = buildClient(properties);
        ensureBucket();
    }

    @Override
    public String putManifest(UUID connectorId, UUID versionId, byte[] manifestBytes) {
        String key = key(connectorId, versionId);
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(properties.getBucket())
                            .key(key)
                            .contentType("application/yaml")
                            .build(),
                    RequestBody.fromBytes(manifestBytes));
            return "s3://" + properties.getBucket() + "/" + key;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "S3 put failed: " + e.getMessage());
        }
    }

    @Override
    public String putNamed(UUID connectorId, UUID versionId, String fileName, byte[] bytes) {
        String key = "connectors/" + connectorId + "/" + versionId + "/" + fileName;
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(properties.getBucket())
                            .key(key)
                            .contentType("application/json")
                            .build(),
                    RequestBody.fromBytes(bytes));
            return "s3://" + properties.getBucket() + "/" + key;
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "S3 put failed: " + e.getMessage());
        }
    }

    @Override
    public byte[] getManifest(String artifactUri) {
        ParsedS3Uri parsed = parse(artifactUri);
        try {
            return s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(parsed.bucket())
                    .key(parsed.key())
                    .build()).asByteArray();
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "S3 get failed: " + e.getMessage());
        }
    }

    private void ensureBucket() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(properties.getBucket()).build());
        } catch (NoSuchBucketException e) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(properties.getBucket()).build());
        } catch (Exception e) {
            // MinIO may return 404 differently; try create once.
            try {
                s3Client.createBucket(CreateBucketRequest.builder().bucket(properties.getBucket()).build());
            } catch (Exception ignored) {
                // Bucket may already exist from concurrent create.
            }
        }
    }

    private static S3Client buildClient(ArtifactProperties properties) {
        if (properties.getEndpoint() == null || properties.getEndpoint().isBlank()) {
            throw new IllegalStateException("app.artifacts.endpoint is required for s3 mode");
        }
        var builder = S3Client.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey())))
                .endpointOverride(URI.create(properties.getEndpoint()))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyleAccess())
                        .build());
        return builder.build();
    }

    private static String key(UUID connectorId, UUID versionId) {
        return "connectors/" + connectorId + "/" + versionId + "/manifest.yaml";
    }

    private static ParsedS3Uri parse(String artifactUri) {
        if (artifactUri == null || !artifactUri.startsWith("s3://")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "artifactUri must be s3://bucket/key");
        }
        String rest = artifactUri.substring("s3://".length());
        int slash = rest.indexOf('/');
        if (slash < 1) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid s3 artifactUri");
        }
        return new ParsedS3Uri(rest.substring(0, slash), rest.substring(slash + 1));
    }

    private record ParsedS3Uri(String bucket, String key) {
    }
}
