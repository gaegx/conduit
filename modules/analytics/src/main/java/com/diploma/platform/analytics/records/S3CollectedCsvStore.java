package com.diploma.platform.analytics.records;

import java.net.URI;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.CreateBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.NoSuchBucketException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
@ConditionalOnProperty(prefix = "app.artifacts", name = "type", havingValue = "s3")
public class S3CollectedCsvStore implements CollectedCsvStore {

    private final String bucket;
    private final S3Client s3Client;

    public S3CollectedCsvStore(
            @Value("${app.artifacts.bucket:connectors}") String bucket,
            @Value("${app.artifacts.endpoint:}") String endpoint,
            @Value("${app.artifacts.region:us-east-1}") String region,
            @Value("${app.artifacts.access-key:}") String accessKey,
            @Value("${app.artifacts.secret-key:}") String secretKey,
            @Value("${app.artifacts.path-style-access:true}") boolean pathStyleAccess) {
        this.bucket = bucket;
        var builder = S3Client.builder()
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(accessKey, secretKey)))
                .serviceConfiguration(S3Configuration.builder().pathStyleAccessEnabled(pathStyleAccess).build());
        if (endpoint != null && !endpoint.isBlank()) {
            builder.endpointOverride(URI.create(endpoint));
        }
        this.s3Client = builder.build();
        ensureBucket();
    }

    @Override
    public String put(String key, byte[] csv) {
        s3Client.putObject(
                PutObjectRequest.builder()
                        .bucket(bucket)
                        .key(key)
                        .contentType("text/csv")
                        .build(),
                RequestBody.fromBytes(csv));
        return uri(key);
    }

    @Override
    public String uri(String key) {
        return "s3://" + bucket + "/" + key;
    }

    private void ensureBucket() {
        try {
            s3Client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (NoSuchBucketException ex) {
            s3Client.createBucket(CreateBucketRequest.builder().bucket(bucket).build());
        }
    }
}
