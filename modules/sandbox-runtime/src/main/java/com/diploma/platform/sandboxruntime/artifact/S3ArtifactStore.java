package com.diploma.platform.sandboxruntime.artifact;

import java.net.URI;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "s3")
public class S3ArtifactStore implements ArtifactStore {

    private final S3Client s3Client;

    public S3ArtifactStore(ArtifactProperties properties) {
        if (properties.getEndpoint() == null || properties.getEndpoint().isBlank()) {
            throw new IllegalStateException("app.artifacts.endpoint is required for s3 mode");
        }
        this.s3Client = S3Client.builder()
                .region(Region.of(properties.getRegion()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.getAccessKey(), properties.getSecretKey())))
                .endpointOverride(URI.create(properties.getEndpoint()))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(properties.isPathStyleAccess())
                        .build())
                .build();
    }

    @Override
    public byte[] getManifest(String artifactUri) {
        if (artifactUri == null || !artifactUri.startsWith("s3://")) {
            throw new IllegalArgumentException("artifactUri must be s3://bucket/key");
        }
        String rest = artifactUri.substring("s3://".length());
        int slash = rest.indexOf('/');
        if (slash < 1) {
            throw new IllegalArgumentException("Invalid s3 artifactUri");
        }
        String bucket = rest.substring(0, slash);
        String key = rest.substring(slash + 1);
        return s3Client.getObjectAsBytes(GetObjectRequest.builder().bucket(bucket).key(key).build()).asByteArray();
    }
}
