package net.mixednutz.app.server.job;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.ZonedDateTime;
import java.util.Collections;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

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

import net.mixednutz.api.core.model.TimelineElement;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeedContent.ExternalFeedContentPK;
import net.mixednutz.app.server.entity.ExternalFeedContent.TimelineType;
import net.mixednutz.app.server.entity.ExternalFeedTimelineElement;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.Role;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.post.journal.Journal;
import net.mixednutz.app.server.manager.ExternalFeedManager;

/**
 * Runs without a test-wide transaction, so commits happen as they do in the
 * scheduled jobs: the job's transaction commits and closes before the crosspost
 * is recorded.
 */
@DataJpaTest
@Import(ScheduledCrossposter.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class ScheduledCrossposterTest {

	private static final String URI = "at://did:plc:me/app.bsky.feed.post/1";

	@Autowired
	private EntityManager em;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private ScheduledCrossposter crossposter;

	@MockBean
	private ExternalFeedManager externalFeedManager;

	private TransactionTemplate tx;
	private User author;
	private User someoneElse;
	private AbstractFeed feed;
	private ExternalFeedContent crosspost;
	private Long journalId;

	@BeforeEach
	public void setUp() {
		tx = new TransactionTemplate(transactionManager);
		crossposter.setExecutor(Runnable::run);
		crossposter.setDelayMillis(0);

		// What ExternalFeedManager.crosspost leaves behind: a saved CROSSPOST row
		tx.executeWithoutResult(status -> {
			author = persistUser("author", "ROLE_ADMIN");
			someoneElse = persistUser("someoneelse", "ROLE_USER");

			Oauth1AuthenticatedFeed f = new Oauth1AuthenticatedFeed();
			f.setProviderId("bluesky");
			f.setUser(author);
			em.persist(f);
			feed = f;

			TimelineElement element = new TimelineElement();
			element.setUri(URI);
			element.setProviderId(URI);
			element.setType(new TimelineElement.Type("Post", "test", "test_post"));
			element.setPostedOnDate(ZonedDateTime.now());
			ExternalFeedTimelineElement persisted = new ExternalFeedTimelineElement(element);
			em.persist(persisted);
			crosspost = new ExternalFeedContent(f, persisted, TimelineType.CROSSPOST);
			em.persist(crosspost);

			Journal journal = new Journal();
			journal.setAuthor(author);
			journal.setAuthorId(author.getUserId());
			em.persist(journal);
			journalId = journal.getId();
		});
		when(externalFeedManager.crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap()))
			.thenReturn(Optional.of(crosspost));
	}

	@AfterEach
	public void tearDown() {
		tx.executeWithoutResult(status -> {
			Journal journal = em.find(Journal.class, journalId);
			if (journal != null) {
				em.remove(journal);
			}
			em.flush();
			// Journal.crossposts cascades the remove, so the row may already be gone
			ExternalFeedContent content = em.find(ExternalFeedContent.class,
					new ExternalFeedContentPK(feed.getFeedId(), URI));
			if (content != null) {
				em.remove(content);
			}
			em.remove(em.find(ExternalFeedTimelineElement.class, URI));
			em.remove(em.find(Oauth1AuthenticatedFeed.class, feed.getFeedId()));
			em.flush();
			em.remove(em.find(User.class, author.getUserId()));
			em.remove(em.find(User.class, someoneElse.getUserId()));
		});
	}

	@Test
	public void savesTheCrosspostOnThePostAfterTheJobCommits() {
		tx.executeWithoutResult(status -> {
			Journal journal = em.find(Journal.class, journalId);
			crossposter.crosspostAfterCommit(feed, journal, "title", "https://example.com/post",
					null, null, Collections.emptyMap());
			// Nothing is sent until the job's transaction commits
			verify(externalFeedManager, never()).crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap());
		});

		verify(externalFeedManager).crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap());
		assertEquals(Collections.singleton(URI), crosspostUris());
	}

	@Test
	public void sendsNothingWhenTheJobRollsBack() {
		tx.executeWithoutResult(status -> {
			Journal journal = em.find(Journal.class, journalId);
			crossposter.crosspostAfterCommit(feed, journal, "title", "https://example.com/post",
					null, null, Collections.emptyMap());
			status.setRollbackOnly();
		});

		verify(externalFeedManager, never()).crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap());
		assertEquals(Collections.emptySet(), crosspostUris());
	}

	@Test
	public void sendsNothingToAFeedOfSomeoneElse() {
		tx.executeWithoutResult(status -> em.find(Oauth1AuthenticatedFeed.class, feed.getFeedId())
				.setUser(em.find(User.class, someoneElse.getUserId())));

		tx.executeWithoutResult(status -> {
			Journal journal = em.find(Journal.class, journalId);
			crossposter.crosspostAfterCommit(em.find(Oauth1AuthenticatedFeed.class, feed.getFeedId()),
					journal, "title", "https://example.com/post", null, null, Collections.emptyMap());
		});

		verify(externalFeedManager, never()).crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap());
		assertEquals(Collections.emptySet(), crosspostUris());
	}

	@Test
	public void sendsNothingForAMemberWhoMayNotPost() {
		// They own the feed and wrote the post, but lack the role
		tx.executeWithoutResult(status -> {
			User member = em.find(User.class, someoneElse.getUserId());
			em.find(Oauth1AuthenticatedFeed.class, feed.getFeedId()).setUser(member);
			Journal journal = em.find(Journal.class, journalId);
			journal.setAuthor(member);
			journal.setAuthorId(member.getUserId());
		});

		tx.executeWithoutResult(status -> crossposter.crosspostAfterCommit(
				em.find(Oauth1AuthenticatedFeed.class, feed.getFeedId()),
				em.find(Journal.class, journalId), "title", "https://example.com/post",
				null, null, Collections.emptyMap()));

		verify(externalFeedManager, never()).crosspost(any(AbstractFeed.class), any(), any(), any(), any(), anyMap());
	}

	private User persistUser(String username, String role) {
		User user = new User();
		user.setUsername(username);
		user.setPassword("x");
		user.getRoles().add(new Role(user, role));
		em.persist(user);
		return user;
	}

	private Set<String> crosspostUris() {
		return tx.execute(status -> {
			Journal journal = em.find(Journal.class, journalId);
			assertNotNull(journal);
			return journal.getCrossposts() == null ? Collections.<String>emptySet()
					: journal.getCrossposts().stream()
						.map(c -> c.getId().getUri())
						.collect(Collectors.toSet());
		});
	}

}
