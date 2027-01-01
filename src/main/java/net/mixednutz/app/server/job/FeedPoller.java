package net.mixednutz.app.server.job;

import java.util.HashMap;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import net.mixednutz.api.core.model.PageRequest;
import net.mixednutz.api.model.IPage;
import net.mixednutz.api.model.IPageRequest;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.VisibilityType;
import net.mixednutz.app.server.manager.ExternalFeedManager;
import net.mixednutz.app.server.repository.ExternalFeedRepository;

/**
 * Polls every external feed's timelines. Each feed is polled in its own
 * transaction: a feed that fails rolls back only its own writes, never the
 * other feeds' (with one transaction for the whole poll, one bad feed marked
 * it rollback-only and undid everything).
 */
@Component
public class FeedPoller {
	
	private static final Logger LOG = LoggerFactory.getLogger(FeedPoller.class);
	
	@Autowired
	private ExternalFeedRepository externalFeedRepository;
	
	@Autowired
	private ExternalFeedManager externalFeedManager;
	
	@PersistenceContext
	private EntityManager em;
	
	private TransactionTemplate transactionTemplate;
	
	/** Where each feed's next home timeline poll continues */
	private Map<AbstractFeed, IPageRequest<Object>> nextPages = new HashMap<>();
	/** Where each feed's next user timeline poll continues */
	private Map<AbstractFeed, IPageRequest<Object>> nextUserPages = new HashMap<>();
	
	@Autowired
	public void setTransactionManager(PlatformTransactionManager transactionManager) {
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.transactionTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Scheduled(cron="0 0/5 * * * ?")
	public void poll() {
		/*
		 * TODO 
		 * Test scheduleing in actual app (in progress...)
		 * Oauth Expiration / Refresh (TEST)
		 * nextPages Expiration
		 * 
		 */
		for (AbstractFeed feed: getActiveFeeds()) {
			try {
				IPageRequest<Object> nextPage = transactionTemplate.execute(status -> pollFeed(feed));
				rememberNextPage(nextPages, feed, nextPage);
			} catch (Exception e) {
				LOG.error("{} Feed {} poll failed", feed.getProviderId(), feed.getFeedId(), e);
			}
		}
	}
	
	@Scheduled(cron="0 2/10 * * * ?")
	public void pollUser() {
		/*
		 * TODO 
		 * Test scheduleing in actual app (in progress...)
		 * Oauth Expiration / Refresh (TEST)
		 * nextPages Expiration
		 * 
		 */
		for (AbstractFeed feed: getActiveFeeds()) {
			if (!VisibilityType.PRIVATE.equals(feed.getVisibility())) {
				try {
					IPageRequest<Object> nextPage = transactionTemplate.execute(status -> pollUserFeed(feed));
					rememberNextPage(nextUserPages, feed, nextPage);
				} catch (Exception e) {
					LOG.error("{} Feed {} poll failed", feed.getProviderId(), feed.getFeedId(), e);
				}
			} else {
				LOG.info("Skipping Private Feed:{}", feed.getFeedId());
			}
		}
	}
	
	/**
	 * Polls one feed's home timeline, inside that feed's own transaction.
	 * 
	 * @return the page to poll next time, or null to keep the current one
	 */
	protected IPageRequest<Object> pollFeed(AbstractFeed detachedFeed) {
		AbstractFeed feed = em.find(AbstractFeed.class, detachedFeed.getFeedId());
		if (feed==null) {
			return null; // deleted since the poll started
		}
		IPage<?,Object> page;
		if (!nextPages.containsKey(feed)) {
			LOG.info("Polling {} Feed:{}", feed.getProviderId(), feed.getFeedId());
			page = externalFeedManager.pollTimeline(feed);
		} else {
			IPageRequest<String> nextPageStr = toStringPageRequest(nextPages.get(feed));
			LOG.info("Polling Feed:{} With Page:{}", feed.getFeedId(), nextPageStr);
			page = externalFeedManager.pollTimeline(feed, nextPageStr);
		}
		return nextPageOf(feed, page);
	}
	
	/**
	 * Polls one feed's user timeline, inside that feed's own transaction.
	 * 
	 * @return the page to poll next time, or null to keep the current one
	 */
	protected IPageRequest<Object> pollUserFeed(AbstractFeed detachedFeed) {
		AbstractFeed feed = em.find(AbstractFeed.class, detachedFeed.getFeedId());
		if (feed==null) {
			return null; // deleted since the poll started
		}
		IPage<?,Object> page;
		if (!nextUserPages.containsKey(feed)) {
			LOG.info("Polling Feed:{}", feed.getFeedId());
			page = externalFeedManager.pollUserTimeline(feed);
		} else {
			IPageRequest<String> nextPageStr = toStringPageRequest(nextUserPages.get(feed));
			LOG.info("Polling Feed:{} With Page:{}", feed.getFeedId(), nextPageStr);
			page = externalFeedManager.pollUserTimeline(feed, nextPageStr);
		}
		return nextPageOf(feed, page);
	}
	
	private IPageRequest<String> toStringPageRequest(IPageRequest<Object> nextPage) {
		if (nextPage.getStart()!=null) {
			return PageRequest.next(nextPage.getStart().toString(), nextPage.getPageSize(), 
					nextPage.getDirection());
		}
		return PageRequest.first(nextPage.getPageSize(), 
				nextPage.getDirection(), String.class);
	}
	
	private IPageRequest<Object> nextPageOf(AbstractFeed feed, IPage<?,Object> page) {
		if (page==null) {
			LOG.warn("{} Feed {} returned null page", feed.getProviderId(), feed.getFeedId());
			return null;
		}
		LOG.info("Feed:{}, Found {} items", feed.getFeedId(), page.getItems()!=null?page.getItems().size():0);
		if (page.getItems()==null || page.getItems().isEmpty()) {
			return null;
		}
		LOG.info("Feed:{}, Putting PagingObject: {}", feed.getFeedId(), page.getReversePage());
		LOG.info("Feed:{}, nextPage: {}", feed.getFeedId(), page.getNextPage());
		return page.getNextPage();
	}
	
	/**
	 * Moves a feed to its next page only after its transaction committed, so a
	 * rolled-back poll is retried from the same place instead of skipping the
	 * items it failed to save.
	 */
	private void rememberNextPage(Map<AbstractFeed, IPageRequest<Object>> pages, 
			AbstractFeed feed, IPageRequest<Object> nextPage) {
		if (nextPage!=null) {
			pages.put(feed, nextPage);
		}
	}
	
	protected Iterable<AbstractFeed> getActiveFeeds() {
		return externalFeedRepository.findAll();
	}
	
}
