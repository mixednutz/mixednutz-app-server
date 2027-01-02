package net.mixednutz.app.server.job;

import java.util.HashSet;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import jakarta.annotation.PreDestroy;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.hibernate.Hibernate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import net.mixednutz.app.server.entity.CrosspostsAware;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.post.Post;
import net.mixednutz.app.server.manager.ExternalFeedManager;
import net.mixednutz.app.server.security.PostPermissions;

/**
 * Crossposts a post published or updated by a scheduled job, then records the
 * crosspost on the post.
 * <p>
 * The crosspost runs on a worker thread, 2 seconds after the job's transaction
 * commits, so the post is visible before the feed fetches its link preview.
 * By then the job's session is closed and its copy of the post is detached,
 * so the post is re-loaded in a new transaction to record the crosspost.
 */
@Component
public class ScheduledCrossposter {

	private static final Logger LOGGER = LoggerFactory.getLogger(ScheduledCrossposter.class);

	private static final long DEFAULT_DELAY_MILLIS = 2000;

	@Autowired
	private ExternalFeedManager externalFeedManager;

	@PersistenceContext
	private EntityManager em;

	private final TransactionTemplate newTransaction;

	private final ExecutorService defaultExecutor = Executors.newFixedThreadPool(2);

	private Executor executor = defaultExecutor;

	private long delayMillis = DEFAULT_DELAY_MILLIS;

	@Autowired
	public ScheduledCrossposter(PlatformTransactionManager transactionManager) {
		this.newTransaction = new TransactionTemplate(transactionManager);
		// The crosspost may be saved from an afterCommit callback (in tests), where
		// joining the finished transaction would save nothing
		this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	/**
	 * Call from inside the job's transaction. The crosspost is sent after that
	 * transaction commits, and not at all if it rolls back, or if the
	 * author of the post doesn't own the feed or isn't allowed to post.
	 */
	public void crosspostAfterCommit(AbstractFeed feed, Post<?> post, String text, String url,
			String[] tags, ExternalFeedContent inReplyTo, Map<String, Object> externalFeedData) {
		if (!PostPermissions.canPostTo(post.getAuthor(), feed)) {
			LOGGER.warn("Not crossposting {} to feed {}, because the author doesn't own it or may not post", 
					url, feed.getFeedId());
			return;
		}
		// Read while the session is open; the worker thread can't touch the post
		Class<?> postClass = Hibernate.getClass(post);
		Long postId = post.getId();
		Runnable task = () -> executor.execute(
				() -> crosspost(feed, postClass, postId, text, url, tags, inReplyTo, externalFeedData));

		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					task.run();
				}
			});
		} else {
			task.run();
		}
	}

	private void crosspost(AbstractFeed feed, Class<?> postClass, Long postId, String text, String url,
			String[] tags, ExternalFeedContent inReplyTo, Map<String, Object> externalFeedData) {
		try {
			if (delayMillis > 0) {
				Thread.sleep(delayMillis);
			}
			externalFeedManager.crosspost(feed, text, url, tags, inReplyTo, externalFeedData)
				.ifPresent(crosspost -> newTransaction.executeWithoutResult(
						status -> saveCrosspost(feed, postClass, postId, crosspost)));
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			LOGGER.error("Interrupted before crossposting to {} {}", feed.getType(), feed.getFeedId(), e);
		} catch (Throwable e) {
			// Log and swallow error
			LOGGER.error("Unable to crosspost to {} {}", feed.getType(), feed.getFeedId(), e);
		}
	}

	private void saveCrosspost(AbstractFeed feed, Class<?> postClass, Long postId,
			ExternalFeedContent crosspost) {
		Object post = em.find(postClass, postId);
		if (!(post instanceof CrosspostsAware)) {
			LOGGER.warn("Unable to save {} {} crosspost {} because {} {} isn't CrosspostsAware",
					feed.getType(), feed.getFeedId(), crosspost.getId().getUri(), postClass.getSimpleName(), postId);
			return;
		}
		// ExternalFeedManager already saved the crosspost in its own transaction
		ExternalFeedContent managed = em.find(ExternalFeedContent.class, crosspost.getId());
		if (managed == null) {
			managed = crosspost;
		}
		CrosspostsAware crosspostsAware = (CrosspostsAware) post;
		if (crosspostsAware.getCrossposts() == null) {
			crosspostsAware.setCrossposts(new HashSet<>());
		}
		crosspostsAware.getCrossposts().add(managed);
		LOGGER.info("Saved {} crosspost {} on {} {}",
				feed.getProviderId(), crosspost.getId().getUri(), postClass.getSimpleName(), postId);
	}

	void setExecutor(Executor executor) {
		this.executor = executor;
	}

	void setDelayMillis(long delayMillis) {
		this.delayMillis = delayMillis;
	}

	@PreDestroy
	public void shutdown() {
		defaultExecutor.shutdown();
	}

}
