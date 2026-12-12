package net.mixednutz.app.server.job;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;
import javax.persistence.metamodel.EntityType;
import javax.persistence.metamodel.Metamodel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import net.mixednutz.api.model.ITimelineElement;
import net.mixednutz.api.model.IUserSmall;
import net.mixednutz.app.server.entity.CrosspostsAware;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.repository.ExternalFeedRepository;

/**
 * Deletes polled feed content (the home timelines FeedPoller saves) once it is
 * older than the retention period.
 * <p>
 * Kept regardless of age:
 * <ul>
 * <li>Content any {@link CrosspostsAware} entity (journal, chapter)
 * references as a crosspost</li>
 * <li>Rows saved as CROSSPOST or USER (the feed account's own timeline)</li>
 * <li>Posts by the feed's own account, whatever the row's type. FeedPoller's
 * save is a merge, so a later home poll overwrites a USER or CROSSPOST row's
 * type with HOME</li>
 * <li>Posts whose author can't be read (kept rather than guessed at)</li>
 * </ul>
 * Stored post bodies (x_content) that no feed row points to any more are
 * removed afterwards.
 */
@Component
public class FeedContentCleanupJob {

	private static final Logger LOG = LoggerFactory.getLogger(FeedContentCleanupJob.class);

	static final int BATCH_SIZE = 500;

	private static final String CANDIDATES_SELECT =
			"select c from ExternalFeedContent c"
			+ " where c.id.feedId = :feedId"
			+ " and c.type not in (:keptTypes)"
			+ " and c.element.providerPostedOnDate < :cutoff";

	private static final String NOT_CROSSPOSTED_BY =
			" and not exists (select p from %s p join p.crossposts x"
			+ " where x.id.feedId = c.id.feedId and x.id.uri = c.id.uri)";

	private static final String CANDIDATES_ORDER =
			" order by c.element.providerPostedOnDate, c.id.uri";

	private static final String ORPHANED_ELEMENTS_DELETE =
			"delete from ExternalFeedTimelineElement e"
			+ " where e.providerPostedOnDate < :cutoff"
			+ " and not exists (select c from ExternalFeedContent c where c.id.uri = e.uri)";

	private static final List<ExternalFeedContent.TimelineType> KEPT_TYPES = List.of(
			ExternalFeedContent.TimelineType.USER,
			ExternalFeedContent.TimelineType.CROSSPOST);

	@PersistenceContext
	private EntityManager em;

	@Autowired
	private ExternalFeedRepository externalFeedRepository;

	private final TransactionTemplate transactionTemplate;

	@Value("${mixednutz.feeds.cleanup.retention-days:7}")
	private int retentionDays;

	@Autowired
	public FeedContentCleanupJob(PlatformTransactionManager transactionManager) {
		this.transactionTemplate = new TransactionTemplate(transactionManager);
	}

	@Scheduled(cron="${mixednutz.feeds.cleanup.cron:0 30 3 * * ?}")
	@Caching(evict = {
			@CacheEvict(value="externalHomeFeed", allEntries=true),
			@CacheEvict(value="externalUserFeed", allEntries=true),
			@CacheEvict(value="externalUserFeeds", allEntries=true)})
	public void cleanup() {
		cleanup(ZonedDateTime.now().minusDays(retentionDays));
	}

	void cleanup(ZonedDateTime cutoff) {
		LOG.info("Cleaning up feed content posted before {}", cutoff);
		String candidatesQuery = buildCandidatesQuery(em.getMetamodel());
		int deleted = 0;
		for (AbstractFeed feed : externalFeedRepository.findAll()) {
			// One transaction per feed, so a failure only rolls back that feed
			try {
				Integer feedDeleted = transactionTemplate.execute(status -> cleanupFeed(feed, cutoff, candidatesQuery));
				deleted += feedDeleted != null ? feedDeleted : 0;
			} catch (RuntimeException e) {
				LOG.error("{} Feed {} cleanup failed", feed.getProviderId(), feed.getFeedId(), e);
			}
		}
		try {
			Integer orphans = transactionTemplate.execute(status -> em.createQuery(ORPHANED_ELEMENTS_DELETE)
					.setParameter("cutoff", cutoff)
					.executeUpdate());
			LOG.info("Feed content cleanup done: {} feed rows and {} stored posts deleted", deleted, orphans);
		} catch (RuntimeException e) {
			LOG.error("Deleting orphaned feed content failed", e);
		}
	}

	private int cleanupFeed(AbstractFeed feed, ZonedDateTime cutoff, String candidatesQuery) {
		int deleted = 0;
		int kept = 0;
		List<ExternalFeedContent> batch;
		do {
			// Deleted rows drop out of the next query, so only the kept ones are skipped
			batch = em.createQuery(candidatesQuery, ExternalFeedContent.class)
					.setParameter("feedId", feed.getFeedId())
					.setParameter("keptTypes", KEPT_TYPES)
					.setParameter("cutoff", cutoff)
					.setFirstResult(kept)
					.setMaxResults(BATCH_SIZE)
					.getResultList();
			for (ExternalFeedContent content : batch) {
				if (isOwnOrUnknown(feed, content.getElement())) {
					kept++;
				} else {
					em.remove(content);
					deleted++;
				}
			}
			em.flush();
			em.clear();
		} while (batch.size() == BATCH_SIZE);

		if (deleted > 0 || kept > 0) {
			LOG.info("{} Feed {}: deleted {} old posts, kept {} by the feed's own account",
					feed.getProviderId(), feed.getFeedId(), deleted, kept);
		}
		return deleted;
	}

	/**
	 * Builds the query for deletable rows, with one crosspost check per entity
	 * that implements {@link CrosspostsAware} (Journal, and Chapter when the
	 * series module is present). Each entity is named on its own: an HQL query
	 * on the interface itself is split into one query per implementor, so
	 * content crossposted by one would still be returned by the others.
	 */
	static String buildCandidatesQuery(Metamodel metamodel) {
		List<String> entityNames = new ArrayList<>();
		for (EntityType<?> entity : metamodel.getEntities()) {
			if (CrosspostsAware.class.isAssignableFrom(entity.getJavaType())) {
				entityNames.add(entity.getName());
			}
		}
		Collections.sort(entityNames);
		StringBuilder query = new StringBuilder(CANDIDATES_SELECT);
		for (String entityName : entityNames) {
			query.append(String.format(NOT_CROSSPOSTED_BY, entityName));
		}
		return query.append(CANDIDATES_ORDER).toString();
	}

	/**
	 * True when the element was posted by the feed's own account, or when that
	 * can't be determined.
	 */
	static boolean isOwnOrUnknown(AbstractFeed feed, ITimelineElement element) {
		String feedAccount = normalizeUsername(feed.getUsername());
		String author;
		try {
			IUserSmall postedBy = element != null ? element.getPostedByUser() : null;
			author = postedBy != null ? normalizeUsername(postedBy.getUsername()) : null;
		} catch (RuntimeException e) {
			// A stored element that didn't deserialize
			author = null;
		}
		if (feedAccount == null || author == null) {
			return true;
		}
		return feedAccount.equals(author);
	}

	/**
	 * Feeds store the handle as the provider returns it ("name.bsky.social"),
	 * while posts may prefix it ("@name.bsky.social").
	 */
	static String normalizeUsername(String username) {
		if (username == null) {
			return null;
		}
		String trimmed = username.trim();
		if (trimmed.startsWith("@")) {
			trimmed = trimmed.substring(1);
		}
		return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
	}

}
