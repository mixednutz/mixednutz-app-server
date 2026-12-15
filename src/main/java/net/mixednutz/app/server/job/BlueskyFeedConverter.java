package net.mixednutz.app.server.job;

import java.util.ArrayList;
import java.util.List;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.social.bluesky.api.impl.BlueskyTemplate;
import org.springframework.social.bluesky.connect.BlueskyConnectionFactory;
import org.springframework.social.oauth2.AccessGrant;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import net.mixednutz.api.BlueskyConfig;
import net.mixednutz.api.BlueskyConfig.BlueskyConnectionProperties;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.repository.ExternalFeedRepository;

/**
 * One-time conversion of Bluesky feeds connected before Bluesky used OAuth2
 * connections. Those feeds have OAuth1 credentials without tokens and logged in
 * with the configured handle and app password
 * (<code>mixednutz.social.bluesky.handle/password</code>) on every call.
 * <p>
 * For each feed id in <code>mixednutz.social.bluesky.convert-feed-ids</code>
 * (comma-separated) that still has OAuth1 credentials, this logs in once with
 * the configured account, stores the tokens as new OAuth2 credentials and
 * switches the feed to them. The feed keeps its id, so its crossposts stay
 * linked. Each feed gets its own login, so no two feeds share a refresh token.
 * Feeds already converted are skipped, so leaving the property set is harmless.
 * The old OAuth1 credentials row is left as it was.
 */
@Component
@Profile("bluesky")
@ConditionalOnProperty(prefix = "mixednutz.social.bluesky", name = "convert-feed-ids")
public class BlueskyFeedConverter {

	private static final Logger LOG = LoggerFactory.getLogger(BlueskyFeedConverter.class);

	static final String SWITCH_FEED_SQL = "update x_feed set type = :type, cred_oauth2_id = :credId,"
			+ " cred_oauth1_id = null where feed_id = :feedId and type = :oldType";

	@PersistenceContext
	private EntityManager em;

	@Autowired
	private ExternalFeedRepository feedRepository;

	@Autowired
	private BlueskyConnectionFactory connectionFactory;

	@Autowired
	private BlueskyConfig blueskyConfig;

	@Value("${mixednutz.social.bluesky.convert-feed-ids}")
	private String feedIds;

	private final TransactionTemplate transactionTemplate;

	@Autowired
	public BlueskyFeedConverter(PlatformTransactionManager transactionManager) {
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	@EventListener(ApplicationReadyEvent.class)
	public void convert() {
		BlueskyConnectionProperties props = blueskyConfig.getBluesky();
		String handle = props != null ? props.getHandle() : null;
		String password = props != null ? props.getPassword() : null;
		for (Long feedId : parseIds(feedIds)) {
			try {
				convert(feedId, handle, password);
			} catch (RuntimeException e) {
				LOG.error("Converting Bluesky feed {} to OAuth2 failed", feedId, e);
			}
		}
	}

	void convert(Long feedId, String handle, String password) {
		AbstractFeed feed = feedRepository.findById(feedId).orElse(null);
		if (feed == null || !BlueskyConnectionFactory.PROVIDER_ID.equals(feed.getProviderId())) {
			LOG.warn("Feed {} is not a Bluesky feed; not converting it", feedId);
			return;
		}
		if (!(feed instanceof Oauth1AuthenticatedFeed)) {
			LOG.info("Bluesky feed {} already uses OAuth2 credentials", feedId);
			return;
		}
		if (!StringUtils.hasText(handle) || !StringUtils.hasText(password)) {
			LOG.warn("Bluesky feed {} still has OAuth1 credentials, but no handle/password is configured"
					+ " to convert it; reconnect it instead", feedId);
			return;
		}

		AccessGrant grant = connectionFactory.getOAuthOperations()
				.exchangeCredentialsForAccess(handle, password, null);

		Long credId = transactionTemplate.execute(status -> {
			Oauth2Credentials creds = new Oauth2Credentials();
			creds.setProviderId(BlueskyConnectionFactory.PROVIDER_ID);
			creds.setUser(feed.getUser());
			creds.setAuthCode(grant.getAccessToken());
			creds.setRefreshToken(grant.getRefreshToken());
			creds.setExpireTime(grant.getExpireTime());
			em.persist(creds);
			em.flush();
			int updated = em.createNativeQuery(SWITCH_FEED_SQL)
					.setParameter("type", Oauth2Credentials.OAUTH2)
					.setParameter("credId", creds.getId())
					.setParameter("feedId", feedId)
					.setParameter("oldType", Oauth1Credentials.OAUTH1)
					.executeUpdate();
			if (updated != 1) {
				// Someone changed the feed meanwhile: don't leave unused credentials
				status.setRollbackOnly();
				return null;
			}
			return creds.getId();
		});
		if (credId != null) {
			LOG.info("Converted Bluesky feed {} ({}) to OAuth2 credentials {} for {}", feedId,
					feed.getUsername(), credId, BlueskyTemplate.didFromAccessToken(grant.getAccessToken()));
		} else {
			LOG.warn("Bluesky feed {} changed during the conversion; not converted", feedId);
		}
	}

	static List<Long> parseIds(String ids) {
		List<Long> result = new ArrayList<>();
		for (String id : StringUtils.commaDelimitedListToStringArray(ids)) {
			if (StringUtils.hasText(id)) {
				result.add(Long.valueOf(id.trim()));
			}
		}
		return result;
	}

}
