package com.diploma.platform.research.artifact;

import java.net.URI;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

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
public class S3ResearchPackStore implements ResearchPackStore {

    private final ArtifactProperties properties;
    private final S3Client s3Client;

    public S3ResearchPackStore(ArtifactProperties properties) {
        this.properties = properties;
        this.s3Client = buildClient(properties);
        ensureBucket();
    }

    @Override
    public String putPack(String connectorId, String executionId, byte[] packJson) {
        String key = PackKeys.objectKey(connectorId, executionId);
        try {
            s3Client.putObject(
                    PutObjectRequest.builder()
                            .bucket(properties.getBucket())
                            .key(key)
                            .contentType("application/json")
                            .build(),
                    RequestBody.fromBytes(packJson));
            return "s3://" + properties.getBucket() + "/" + key;
        } catch (Exception e) {
            throw new IllegalStateException("S3 put failed: " + e.getMessage(), e);
        }
    }

    @Override
    public byte[] getPack(String resultUri) {
        ParsedS3Uri parsed = parse(resultUri);
        try {
            return s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(parsed.bucket())
                    .key(parsed.key())
                    .build()).asByteArray();
        } catch (Exception e) {
            throw new IllegalArgumentException("S3 get failed: " + e.getMessage(), e);
        }
    }

    private void ensureBucket() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(properties.getBucket()).build());
        } catch (NoSuchBucketException e) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(properties.getBucket()).build());
        } catch (Exception e) {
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
        return S3Client.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(
                                nullToEmpty(properties.getAccessKey()),
                                nullToEmpty(properties.getSecretKey()))))
                .endpointOverride(URI.create(properties.getEndpoint()))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyleAccess())
                        .build())
                .build();
    }

    private static ParsedS3Uri parse(String resultUri) {
        if (resultUri == null || !resultUri.startsWith("s3://")) {
            throw new IllegalArgumentException("resultUri must be s3://bucket/key");
        }
        String rest = resultUri.substring("s3://".length());
        int slash = rest.indexOf('/');
        if (slash < 1) {
            throw new IllegalArgumentException("Invalid s3 resultUri");
        }
        return new ParsedS3Uri(rest.substring(0, slash), rest.substring(slash + 1));
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private record ParsedS3Uri(String bucket, String key) {
    }
}
