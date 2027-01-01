package net.mixednutz.app.server.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.ZonedDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.EntityType;
import jakarta.persistence.metamodel.Metamodel;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

import net.mixednutz.api.core.model.TimelineElement;
import net.mixednutz.api.core.model.UserSmall;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeedContent.ExternalFeedContentPK;
import net.mixednutz.app.server.entity.ExternalFeedContent.TimelineType;
import net.mixednutz.app.server.entity.ExternalFeedTimelineElement;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.post.journal.Journal;

@DataJpaTest
@Import(FeedContentCleanupJob.class)
public class FeedContentCleanupJobTest {

	private static final String FEED_ACCOUNT = "me.bsky.social";

	@Autowired
	private EntityManager em;

	@Autowired
	private FeedContentCleanupJob job;

	private ZonedDateTime cutoff;
	private ZonedDateTime old;
	private ZonedDateTime recent;
	private AbstractFeed feed;
	private AbstractFeed otherFeed;

	@BeforeEach
	public void setUp() {
		cutoff = ZonedDateTime.now().minusDays(7);
		old = cutoff.minusDays(1);
		recent = cutoff.plusDays(1);
		feed = feed(FEED_ACCOUNT);
		otherFeed = feed("other.bsky.social");
	}

	@Test
	public void deletesOldHomeContentAndKeepsTheRest() {
		save(feed, "old-home", "@someone.bsky.social", old, TimelineType.HOME);
		save(feed, "old-own", "@Me.bsky.social", old, TimelineType.HOME);
		save(feed, "old-user", "@someone.bsky.social", old, TimelineType.USER);
		save(feed, "old-crosspost-type", "@someone.bsky.social", old, TimelineType.CROSSPOST);
		save(feed, "recent-home", "@someone.bsky.social", recent, TimelineType.HOME);
		save(feed, "old-no-author", null, old, TimelineType.HOME);
		ExternalFeedContent crossposted = save(feed, "old-crossposted", "@someone.bsky.social", old, TimelineType.HOME);
		Journal journal = new Journal();
		Set<ExternalFeedContent> crossposts = new HashSet<>();
		crossposts.add(crossposted);
		journal.setCrossposts(crossposts);
		em.persist(journal);
		// The same post in two feeds: deleted from one, still in the other
		save(feed, "old-shared", "@someone.bsky.social", old, TimelineType.HOME);
		save(otherFeed, "old-shared", "@someone.bsky.social", old, TimelineType.USER);
		em.flush();
		em.clear();

		job.cleanup(cutoff);
		em.flush();
		em.clear();

		assertDeleted(feed, "old-home");
		assertKept(feed, "old-own");
		assertKept(feed, "old-user");
		assertKept(feed, "old-crosspost-type");
		assertKept(feed, "recent-home");
		assertKept(feed, "old-no-author");
		assertKept(feed, "old-crossposted");
		assertDeleted(feed, "old-shared");
		assertKept(otherFeed, "old-shared");

		assertNull(em.find(ExternalFeedTimelineElement.class, "old-home"), "orphaned post body removed");
		assertNotNull(em.find(ExternalFeedTimelineElement.class, "old-shared"), "post body still used by another feed");
	}

	@Test
	public void handlesMoreThanOneBatch() {
		int total = FeedContentCleanupJob.BATCH_SIZE + 10;
		for (int i = 0; i < total; i++) {
			// Every third post is the feed account's own, so kept rows span batches
			String author = i % 3 == 0 ? "@" + FEED_ACCOUNT : "@someone.bsky.social";
			save(feed, "post-" + i, author, old.minusMinutes(i), TimelineType.HOME);
		}
		em.flush();
		em.clear();

		job.cleanup(cutoff);
		em.flush();
		em.clear();

		long remaining = em.createQuery("select count(c) from ExternalFeedContent c", Long.class)
				.getSingleResult();
		assertEquals((total + 2) / 3, remaining);
	}

	@Test
	public void normalizesUsernames() {
		assertEquals("me.bsky.social", FeedContentCleanupJob.normalizeUsername(" @Me.Bsky.Social "));
		assertNull(FeedContentCleanupJob.normalizeUsername("@"));
		assertNull(FeedContentCleanupJob.normalizeUsername(null));
	}

	@Test
	public void keepsWhenOwnershipCantBeTold() {
		TimelineElement element = element("x", "@someone.bsky.social", old);
		assertFalse(FeedContentCleanupJob.isOwnOrUnknown(feed, element));
		assertTrue(FeedContentCleanupJob.isOwnOrUnknown(feed(null), element));
		assertTrue(FeedContentCleanupJob.isOwnOrUnknown(feed, element("x", null, old)));
		assertTrue(FeedContentCleanupJob.isOwnOrUnknown(feed, null));
	}

	private AbstractFeed feed(String username) {
		Oauth1AuthenticatedFeed f = new Oauth1AuthenticatedFeed();
		f.setProviderId("bluesky");
		f.setUsername(username);
		em.persist(f);
		return f;
	}

	private ExternalFeedContent save(AbstractFeed f, String uri, String author, ZonedDateTime postedOn,
			TimelineType type) {
		ExternalFeedTimelineElement element = em.find(ExternalFeedTimelineElement.class, uri);
		if (element == null) {
			element = new ExternalFeedTimelineElement(element(uri, author, postedOn));
			em.persist(element);
		}
		ExternalFeedContent content = new ExternalFeedContent(f, element, type);
		em.persist(content);
		return content;
	}

	private TimelineElement element(String uri, String author, ZonedDateTime postedOn) {
		TimelineElement element = new TimelineElement();
		element.setUri(uri);
		element.setProviderId(uri);
		element.setType(new TimelineElement.Type("Post", "test", "test_post"));
		element.setPostedOnDate(postedOn);
		if (author != null) {
			UserSmall user = new UserSmall();
			user.setUsername(author);
			element.setPostedByUser(user);
		}
		return element;
	}

	private void assertKept(AbstractFeed f, String uri) {
		assertNotNull(em.find(ExternalFeedContent.class, new ExternalFeedContentPK(f.getFeedId(), uri)),
				uri + " should be kept");
	}

	private void assertDeleted(AbstractFeed f, String uri) {
		assertNull(em.find(ExternalFeedContent.class, new ExternalFeedContentPK(f.getFeedId(), uri)),
				uri + " should be deleted");
	}


	@Test
	public void checksCrosspostsOfEveryCrosspostsAwareEntity() {
		String query = FeedContentCleanupJob.buildCandidatesQuery(em.getMetamodel());
		assertTrue(query.contains("select p from Journal p join p.crossposts"), query);
		assertTrue(query.contains("select p from Chapter p join p.crossposts"), query);
	}

	@Test
	@SuppressWarnings("unchecked")
	public void buildsARunnableQueryWithoutTheSeriesModule() {
		EntityType<Journal> journal = mock(EntityType.class);
		when(journal.getJavaType()).thenReturn(Journal.class);
		when(journal.getName()).thenReturn("Journal");
		EntityType<ExternalFeedContent> content = mock(EntityType.class);
		when(content.getJavaType()).thenReturn(ExternalFeedContent.class);
		when(content.getName()).thenReturn("ExternalFeedContent");
		Metamodel metamodel = mock(Metamodel.class);
		Set<EntityType<?>> entities = new HashSet<>();
		entities.add(journal);
		entities.add(content);
		when(metamodel.getEntities()).thenReturn(entities);

		String query = FeedContentCleanupJob.buildCandidatesQuery(metamodel);
		assertTrue(query.contains("select p from Journal p join p.crossposts"), query);
		assertFalse(query.contains("Chapter"), query);
		assertFalse(query.contains("from ExternalFeedContent p"), query);

		save(feed, "old-home", "@someone.bsky.social", old, TimelineType.HOME);
		em.flush();
		assertEquals(1, em.createQuery(query, ExternalFeedContent.class)
				.setParameter("feedId", feed.getFeedId())
				.setParameter("keptTypes", List.of(TimelineType.USER, TimelineType.CROSSPOST))
				.setParameter("cutoff", cutoff)
				.getResultList().size());
	}

}
