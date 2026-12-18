package net.mixednutz.app.server.manager.impl;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;

import net.mixednutz.api.client.MixednutzClient;
import net.mixednutz.api.core.model.Page;
import net.mixednutz.api.core.model.PageRequest;
import net.mixednutz.api.model.IPageRequest.Direction;
import net.mixednutz.api.model.ITimelineElement;
import net.mixednutz.api.provider.ApiProvider;
import net.mixednutz.api.provider.IOauth2Credentials;
import net.mixednutz.app.server.ApiProviderRegistry;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeedTimelineElement;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.manager.ExternalAccountCredentialsManager;
import net.mixednutz.app.server.repository.ExternalFeedContentRepository;
import net.mixednutz.app.server.repository.ExternalFeedTimelineElementRepository;

@ExtendWith(MockitoExtension.class)
public class ExternalFeedManagerImplTest {

	@Mock
	private ApiProviderRegistry apiProviderRegistry;

	@Mock
	private ExternalAccountCredentialsManager externalAccountCredentialsManager;

	@Mock
	private ExternalFeedTimelineElementRepository externalFeedTimelineElementRepository;

	@Mock
	private ExternalFeedContentRepository externalFeedContentRepository;

	@Mock
	private CacheManager cacheManager;

	@InjectMocks
	private ExternalFeedManagerImpl manager;

	@Test
	@SuppressWarnings("unchecked")
	public void feedWithCredentialsTheProviderDoesNotTakeIsSkipped() {
		// A Bluesky feed connected before Bluesky switched to OAuth2
		Oauth1Credentials creds = new Oauth1Credentials();
		creds.setProviderId("bluesky");
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		feed.setProviderId("bluesky");
		feed.setCredentials(creds);
		when(externalAccountCredentialsManager.refresh(creds)).thenReturn(creds);

		ApiProvider<MixednutzClient, IOauth2Credentials> provider = mock(ApiProvider.class);
		when(provider.getCredentialsInterface()).thenReturn(IOauth2Credentials.class);
		doReturn(provider).when(apiProviderRegistry).getSocialNetworkClient("bluesky");

		assertNull(manager.pollTimeline(feed), "skipped instead of throwing ClassCastException");
		verify(provider, never()).getApi(any());
	}

	@Test
	public void timelineCacheKeyIncludesDirectionAndFeed() {
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		feed.setFeedId(21L);
		Oauth1AuthenticatedFeed other = new Oauth1AuthenticatedFeed();
		other.setFeedId(22L);
		PageRequest<Object> newer = PageRequest.next("2026-12-18T01:00:00Z", 20, Direction.GREATER_THAN);
		PageRequest<Object> older = PageRequest.next("2026-12-18T01:00:00Z", 20, Direction.LESS_THAN);

		assertNotEquals(
				ExternalFeedManagerImpl.getTimelineHash(feed, null, newer, ExternalFeedContent.TimelineType.HOME),
				ExternalFeedManagerImpl.getTimelineHash(feed, null, older, ExternalFeedContent.TimelineType.HOME));
		assertNotEquals(
				ExternalFeedManagerImpl.getTimelineHash(feed, null, newer, ExternalFeedContent.TimelineType.HOME),
				ExternalFeedManagerImpl.getTimelineHash(other, null, newer, ExternalFeedContent.TimelineType.HOME));
	}

	@Test
	public void storingNewItemsClearsTheTimelineCaches() {
		// Otherwise a page's "newer than" check keeps getting its cached empty answer
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		feed.setFeedId(21L);
		ITimelineElement item = mock(ITimelineElement.class);
		when(item.getUri()).thenReturn("at://did:plc:alice/app.bsky.feed.post/1");
		when(externalFeedTimelineElementRepository.save(any(ExternalFeedTimelineElement.class)))
			.thenAnswer(inv -> inv.getArgument(0));
		Cache cache = mock(Cache.class);
		when(cacheManager.getCache(any())).thenReturn(cache);
		Page<ITimelineElement, Object> page = new Page<>();
		page.setItems(Arrays.asList(item));

		manager.saveTimeline(feed, page, ExternalFeedContent.TimelineType.HOME);

		for (String name: ExternalFeedManagerImpl.TIMELINE_CACHES) {
			verify(cacheManager).getCache(name);
		}
		verify(cache, org.mockito.Mockito.times(ExternalFeedManagerImpl.TIMELINE_CACHES.length)).clear();
	}

	@Test
	public void storingNoItemsKeepsTheCaches() {
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		Page<ITimelineElement, Object> page = new Page<>();
		page.setItems(Arrays.asList());

		manager.saveTimeline(feed, page, ExternalFeedContent.TimelineType.HOME);

		verify(cacheManager, never()).getCache(any());
	}

}
