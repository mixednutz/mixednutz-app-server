package net.mixednutz.app.server.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Arrays;
import java.util.Date;

import javax.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.social.bluesky.connect.BlueskyConnectionFactory;
import org.springframework.social.oauth2.AccessGrant;
import org.springframework.social.oauth2.OAuth2Operations;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;

import net.mixednutz.api.BlueskyConfig;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth2AuthenticatedFeed;

/**
 * Runs without a test-wide transaction, so the conversion commits as it does
 * at startup.
 */
@DataJpaTest
@Import(BlueskyFeedConverter.class)
@ActiveProfiles("bluesky")
// The startup run only finds no feed 0; the tests call convert(...) themselves
@TestPropertySource(properties = "mixednutz.social.bluesky.convert-feed-ids=0")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class BlueskyFeedConverterTest {

	static final String DID = "did:plc:me";
	static final String HANDLE = "me.example.com";

	@Autowired
	private EntityManager em;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private BlueskyFeedConverter converter;

	@MockBean
	private BlueskyConnectionFactory connectionFactory;

	@MockBean
	private BlueskyConfig blueskyConfig;

	private OAuth2Operations oauth;
	private TransactionTemplate tx;
	private String accessToken;
	private String refreshToken;

	@BeforeEach
	public void setUp() {
		tx = new TransactionTemplate(transactionManager);
		oauth = mock(OAuth2Operations.class);
		when(connectionFactory.getOAuthOperations()).thenReturn(oauth);
		accessToken = JWT.create().withSubject(DID)
				.withExpiresAt(Date.from(Instant.now().plusSeconds(7200)))
				.sign(Algorithm.HMAC256("test"));
		refreshToken = JWT.create().withSubject(DID).withJWTId("refresh-1")
				.sign(Algorithm.HMAC256("test"));
		when(oauth.exchangeCredentialsForAccess(HANDLE, "app-password", null))
			.thenReturn(new AccessGrant(accessToken, null, refreshToken, 7140L));
	}

	@AfterEach
	public void tearDown() {
		tx.executeWithoutResult(status -> {
			em.createNativeQuery("delete from x_feed").executeUpdate();
			em.createNativeQuery("delete from x_credentials_oauth1").executeUpdate();
			em.createNativeQuery("delete from x_credentials_oauth2").executeUpdate();
		});
	}

	private Long legacyFeed(String providerId) {
		return tx.execute(status -> {
			Oauth1Credentials creds = new Oauth1Credentials();
			creds.setProviderId(providerId);
			em.persist(creds);
			Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
			feed.setProviderId(providerId);
			feed.setUsername(HANDLE);
			feed.setCredentials(creds);
			em.persist(feed);
			return feed.getFeedId();
		});
	}

	private AbstractFeed load(Long feedId) {
		return tx.execute(status -> {
			AbstractFeed feed = em.find(AbstractFeed.class, feedId);
			if (feed instanceof Oauth2AuthenticatedFeed) {
				// Touch the credentials while the session is open
				((Oauth2AuthenticatedFeed) feed).getCredentials().getAuthCode();
			}
			return feed;
		});
	}

	@Test
	public void convertsLegacyFeed_keepingItsId() {
		Long feedId = legacyFeed("bluesky");

		converter.convert(feedId, HANDLE, "app-password");

		AbstractFeed feed = load(feedId);
		assertTrue(feed instanceof Oauth2AuthenticatedFeed, "feed is " + feed.getClass());
		Oauth2Credentials creds = ((Oauth2AuthenticatedFeed) feed).getCredentials();
		assertNotNull(creds);
		assertEquals("bluesky", creds.getProviderId());
		assertEquals(accessToken, creds.getAuthCode());
		assertEquals(refreshToken, creds.getRefreshToken());
		assertNotNull(creds.getExpireTime());
		assertEquals(HANDLE, feed.getUsername());
	}

	@Test
	public void convertedFeed_isSkippedNextTime() {
		Long feedId = legacyFeed("bluesky");
		converter.convert(feedId, HANDLE, "app-password");

		converter.convert(feedId, HANDLE, "app-password");

		// One login only: the second run found the feed already converted
		verify(oauth).exchangeCredentialsForAccess(HANDLE, "app-password", null);
		Number credentials = tx.execute(status -> (Number) em.createNativeQuery(
				"select count(*) from x_credentials_oauth2").getSingleResult());
		assertEquals(1L, credentials.longValue());
	}

	@Test
	public void otherProvidersAndMissingCredentials_areSkipped() {
		Long discordFeedId = legacyFeed("discord");
		Long blueskyFeedId = legacyFeed("bluesky");

		converter.convert(discordFeedId, HANDLE, "app-password");
		converter.convert(blueskyFeedId, HANDLE, null);
		converter.convert(12345L, HANDLE, "app-password");

		verify(oauth, never()).exchangeCredentialsForAccess(anyString(), any(), any());
		assertTrue(load(discordFeedId) instanceof Oauth1AuthenticatedFeed);
		assertTrue(load(blueskyFeedId) instanceof Oauth1AuthenticatedFeed);
	}

	@Test
	public void parseIds() {
		assertEquals(Arrays.asList(21L, 1222L), BlueskyFeedConverter.parseIds(" 21, 1222 ,"));
		assertTrue(BlueskyFeedConverter.parseIds("").isEmpty());
	}

}
