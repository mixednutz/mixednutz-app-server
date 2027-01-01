package net.mixednutz.app.server.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import net.mixednutz.api.core.model.Page;
import net.mixednutz.api.core.model.PageRequest;
import net.mixednutz.api.model.IPageRequest;
import net.mixednutz.api.model.IPageRequest.Direction;
import net.mixednutz.api.model.ITimelineElement;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.VisibilityType;
import net.mixednutz.app.server.manager.ExternalFeedManager;

/**
 * Runs without a test-wide transaction, so each feed's poll commits or rolls
 * back as it does in the scheduler.
 */
@DataJpaTest
@Import(FeedPoller.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class FeedPollerTest {

	@Autowired
	private EntityManager em;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private FeedPoller poller;

	@MockBean
	private ExternalFeedManager externalFeedManager;

	private TransactionTemplate tx;
	private Long goodFeedId;
	private Long badFeedId;

	@BeforeEach
	public void setUp() {
		tx = new TransactionTemplate(transactionManager);
		goodFeedId = feed("discord");
		badFeedId = feed("bluesky");
	}

	@AfterEach
	public void tearDown() {
		tx.executeWithoutResult(status -> {
			em.createNativeQuery("delete from x_feed").executeUpdate();
			em.createNativeQuery("delete from x_credentials_oauth1").executeUpdate();
		});
	}

	private Long feed(String providerId) {
		return tx.execute(status -> {
			Oauth1Credentials creds = new Oauth1Credentials();
			creds.setProviderId(providerId);
			em.persist(creds);
			Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
			feed.setProviderId(providerId);
			feed.setUsername(providerId+"-user");
			feed.setCredentials(creds);
			em.persist(feed);
			return feed.getFeedId();
		});
	}

	private AbstractFeed load(Long feedId) {
		return tx.execute(status -> em.find(AbstractFeed.class, feedId));
	}

	private static AbstractFeed feedWithId(Long feedId) {
		return argThat(feed -> feed!=null && feedId.equals(feed.getFeedId()));
	}

	private static Page<ITimelineElement, Object> pageWithNext(String next) {
		Page<ITimelineElement, Object> page = new Page<>();
		page.setItems(Arrays.asList(mock(ITimelineElement.class)));
		page.setNextPage(PageRequest.next(next, 100, Direction.GREATER_THAN));
		return page;
	}

	/**
	 * What the transactional ExternalFeedManager does when a call fails: its
	 * transaction joins the poll's and marks it rollback-only.
	 */
	private void failInsideJoinedTransaction() {
		try {
			new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
				throw new IllegalStateException("provider failed");
			});
		} catch (IllegalStateException e) {
			// swallowed like FeedPoller's old catch; the transaction stays rollback-only
		}
	}

	@Test
	public void failingFeedDoesNotUndoOtherFeedsWrites() {
		when(externalFeedManager.pollTimeline(feedWithId(goodFeedId))).thenAnswer(inv -> {
			inv.<AbstractFeed>getArgument(0).setLastCrawledHomeTimelineKey("good-key");
			return pageWithNext("good-next");
		});
		when(externalFeedManager.pollTimeline(feedWithId(badFeedId))).thenAnswer(inv -> {
			inv.<AbstractFeed>getArgument(0).setLastCrawledHomeTimelineKey("bad-key");
			failInsideJoinedTransaction();
			throw new IllegalStateException("bad feed");
		});

		poller.poll();

		assertEquals("good-key", load(goodFeedId).getLastCrawledHomeTimelineKey(),
				"the good feed's poll commits even though the other feed failed");
		assertNull(load(badFeedId).getLastCrawledHomeTimelineKey(),
				"only the failing feed's own writes roll back");
	}

	@Test
	@SuppressWarnings("unchecked")
	public void nextPageIsRememberedOnlyAfterCommit() {
		when(externalFeedManager.pollTimeline(feedWithId(goodFeedId)))
			.thenAnswer(inv -> pageWithNext("good-next"));
		// Returns a page, but its transaction can't commit
		when(externalFeedManager.pollTimeline(feedWithId(badFeedId))).thenAnswer(inv -> {
			failInsideJoinedTransaction();
			return pageWithNext("bad-next");
		});
		when(externalFeedManager.pollTimeline(any(AbstractFeed.class), any(IPageRequest.class)))
			.thenAnswer(inv -> pageWithNext("later"));

		poller.poll();
		poller.poll();

		verify(externalFeedManager).pollTimeline(feedWithId(goodFeedId),
				argThat((IPageRequest<String> page) -> "good-next".equals(page.getStart())));
		verify(externalFeedManager, never()).pollTimeline(feedWithId(badFeedId), any(IPageRequest.class));
		verify(externalFeedManager, times(2)).pollTimeline(feedWithId(badFeedId));
	}

	@Test
	@SuppressWarnings("unchecked")
	public void homeAndUserPollsKeepSeparatePositions() {
		tx.executeWithoutResult(status -> em.find(AbstractFeed.class, goodFeedId)
				.setVisibility(VisibilityType.WORLD));
		when(externalFeedManager.pollTimeline(feedWithId(goodFeedId)))
			.thenAnswer(inv -> pageWithNext("home-next"));
		when(externalFeedManager.pollTimeline(any(AbstractFeed.class), any(IPageRequest.class)))
			.thenAnswer(inv -> pageWithNext("home-later"));
		when(externalFeedManager.pollUserTimeline(feedWithId(goodFeedId)))
			.thenAnswer(inv -> pageWithNext("user-next"));
		when(externalFeedManager.pollUserTimeline(any(AbstractFeed.class), any(IPageRequest.class)))
			.thenAnswer(inv -> pageWithNext("user-later"));

		poller.poll();
		poller.pollUser();
		poller.poll();
		poller.pollUser();

		// The first user poll starts on its own, not from the home poll's position
		verify(externalFeedManager).pollUserTimeline(feedWithId(goodFeedId));
		verify(externalFeedManager).pollTimeline(feedWithId(goodFeedId),
				argThat((IPageRequest<String> page) -> "home-next".equals(page.getStart())));
		verify(externalFeedManager).pollUserTimeline(feedWithId(goodFeedId),
				argThat((IPageRequest<String> page) -> "user-next".equals(page.getStart())));
		// The other feed is private
		verify(externalFeedManager, never()).pollUserTimeline(feedWithId(badFeedId));
	}

}
