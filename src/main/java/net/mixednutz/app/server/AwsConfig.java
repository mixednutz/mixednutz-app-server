package net.mixednutz.app.server;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

/**
 * S3 client for the optional photo storage. Photos are always stored locally;
 * they're also copied to S3 when {@code mixednutz.aws.photosBucket} is set.
 * <p>
 * Region: {@code mixednutz.aws.region}, falling back to the older
 * {@code cloud.aws.region.static}, then us-east-1.
 * <p>
 * Credentials: {@code cloud.aws.credentials.access-key} and
 * {@code cloud.aws.credentials.secret-key} when both are set (the property
 * names used with Spring Cloud AWS), otherwise the AWS SDK's default chain
 * (environment variables, system properties, ~/.aws/credentials, container or
 * instance credentials). Credentials are only resolved when S3 is called, so
 * an instance without them still starts.
 * <p>
 * HTTP: the JDK's HttpURLConnection, which is plenty for occasional photo
 * uploads and downloads and adds no HTTP library dependencies.
 */
@Configuration
public class AwsConfig {

	private static final Logger LOG = LoggerFactory.getLogger(AwsConfig.class);

	@Bean(destroyMethod = "close")
	public S3Client s3Client(
			@Value("${mixednutz.aws.region:${cloud.aws.region.static:us-east-1}}") String region,
			@Value("${cloud.aws.credentials.access-key:#{null}}") String accessKey,
			@Value("${cloud.aws.credentials.secret-key:#{null}}") String secretKey) {

		AwsCredentialsProvider credentialsProvider;
		if (accessKey != null && secretKey != null) {
			LOG.info("S3 client: region {}, credentials from cloud.aws.credentials.*", region);
			credentialsProvider = StaticCredentialsProvider.create(
					AwsBasicCredentials.create(accessKey, secretKey));
		} else {
			LOG.info("S3 client: region {}, credentials from the AWS SDK default chain", region);
			credentialsProvider = DefaultCredentialsProvider.builder().build();
		}

		return S3Client.builder()
				.region(Region.of(region))
				.credentialsProvider(credentialsProvider)
				.httpClientBuilder(UrlConnectionHttpClient.builder())
				.build();
	}

}
