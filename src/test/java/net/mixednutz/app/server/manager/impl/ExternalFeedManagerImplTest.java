package net.mixednutz.app.server.manager.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.ZonedDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.PropertyValues;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import net.mixednutz.api.client.MixednutzClient;
import net.mixednutz.api.client.UserClient;
import net.mixednutz.api.core.model.Page;
import net.mixednutz.api.core.model.PageRequest;
import net.mixednutz.api.model.IPage;
import net.mixednutz.api.model.IPageRequest;
import net.mixednutz.api.model.IPageRequest.Direction;
import net.mixednutz.api.model.ITimelineElement;
import net.mixednutz.api.model.IUserSmall;
import net.mixednutz.api.provider.ApiProvider;
import net.mixednutz.api.provider.IOauth2Credentials;
import net.mixednutz.app.server.ApiProviderRegistry;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeedTimelineElement;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth2AuthenticatedFeed;
import net.mixednutz.app.server.entity.User;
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

	@Test
	@SuppressWarnings("unchecked")
	public void continuedUserPollReadsTheUserTimelineNotTheHomeTimeline() {
		Oauth2Credentials creds = new Oauth2Credentials();
		creds.setProviderId("bluesky");
		Oauth2AuthenticatedFeed feed = new Oauth2AuthenticatedFeed();
		feed.setProviderId("bluesky");
		feed.setCredentials(creds);
		when(externalAccountCredentialsManager.refresh(creds)).thenReturn(creds);
		ApiProvider<MixednutzClient, IOauth2Credentials> provider = mock(ApiProvider.class);
		when(provider.getCredentialsInterface()).thenReturn(IOauth2Credentials.class);
		doReturn(provider).when(apiProviderRegistry).getSocialNetworkClient("bluesky");
		MixednutzClient api = mock(MixednutzClient.class);
		when(provider.getApi(creds)).thenReturn(api);
		UserClient<Object> userClient = mock(UserClient.class);
		doReturn(userClient).when(api).getUserClient();
		when(userClient.getUser()).thenReturn(mock(IUserSmall.class));
		Page<ITimelineElement, Object> ownPosts = new Page<>();
		ownPosts.setItems(Arrays.asList());
		IPageRequest<String> next = PageRequest.next("t:2027-01-01T16:08:37Z", 100, Direction.GREATER_THAN);
		doReturn(ownPosts).when(userClient).getUserTimelineStringToken(next);

		assertSame(ownPosts, manager.pollUserTimeline(feed, next));

		verify(api, never()).getTimelineClient();
	}

	@Test
	public void homePollKeepsAnOwnPostOnTheUserTimeline() {
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		feed.setFeedId(21L);
		ITimelineElement own = mock(ITimelineElement.class);
		when(own.getUri()).thenReturn("own");
		ITimelineElement other = mock(ITimelineElement.class);
		when(other.getUri()).thenReturn("other");
		when(externalFeedTimelineElementRepository.save(any(ExternalFeedTimelineElement.class)))
			.thenAnswer(inv -> inv.getArgument(0));
		ExternalFeedContent storedOwn = stored(feed, "own", "2027-01-01T10:00:00Z", 
				ExternalFeedContent.TimelineType.USER);
		when(externalFeedContentRepository.findById(any())).thenReturn(Optional.empty());
		when(externalFeedContentRepository.findById(storedOwn.getId())).thenReturn(Optional.of(storedOwn));
		Page<ITimelineElement, Object> page = new Page<>();
		page.setItems(Arrays.asList(own, other));

		manager.saveTimeline(feed, page, ExternalFeedContent.TimelineType.HOME);

		verify(externalFeedContentRepository, never()).save(
				argThat((ExternalFeedContent content) -> "own".equals(content.getId().getUri())));
		verify(externalFeedContentRepository).save(
				argThat((ExternalFeedContent content) -> "other".equals(content.getId().getUri())
						&& content.getType()==ExternalFeedContent.TimelineType.HOME));
	}

	@Test
	public void homeTimelineIncludesOwnPostsInOrder() {
		Oauth1AuthenticatedFeed feed = new Oauth1AuthenticatedFeed();
		feed.setFeedId(21L);
		List<ExternalFeedContent> homePosts = Arrays.asList(
				stored(feed, "home-4", "2027-01-01T14:00:00Z", ExternalFeedContent.TimelineType.HOME),
				stored(feed, "home-2", "2027-01-01T12:00:00Z", ExternalFeedContent.TimelineType.HOME));
		List<ExternalFeedContent> ownPosts = Arrays.asList(
				stored(feed, "own-3", "2027-01-01T13:00:00Z", ExternalFeedContent.TimelineType.USER),
				stored(feed, "own-1", "2027-01-01T11:00:00Z", ExternalFeedContent.TimelineType.USER));
		when(externalFeedContentRepository.findTimeline(eq(21L), 
				eq(ExternalFeedContent.TimelineType.HOME), any())).thenReturn(homePosts);
		when(externalFeedContentRepository.findTimeline(eq(21L), 
				eq(ExternalFeedContent.TimelineType.USER), any())).thenReturn(ownPosts);
		IPageRequest<String> first = PageRequest.first(3, Direction.LESS_THAN, String.class);

		IPage<? extends ITimelineElement, Instant> home = manager.getTimeline(feed, null, first);
		IPage<? extends ITimelineElement, Instant> user = manager.getUserTimeline(feed, null, first);

		assertEquals(List.of("home-4", "own-3", "home-2"), uris(home));
		assertEquals(Instant.parse("2027-01-01T12:00:00Z"), home.getNextPage().getStart());
		assertEquals(List.of("own-3", "own-1"), uris(user), "only own posts on the user timeline");
	}

	private static List<String> uris(IPage<? extends ITimelineElement, Instant> page) {
		return page.getItems().stream().map(ITimelineElement::getUri).collect(Collectors.toList());
	}

	private static ExternalFeedContent stored(Oauth1AuthenticatedFeed feed, String uri, String postedOn,
			ExternalFeedContent.TimelineType type) {
		ITimelineElement item = mock(ITimelineElement.class);
		when(item.getUri()).thenReturn(uri);
		when(item.getPostedOnDate()).thenReturn(ZonedDateTime.parse(postedOn));
		return new ExternalFeedContent(feed, new ExternalFeedTimelineElement(item), type);
	}

	@Test
	public void crosspostGoesOnlyToAnAccountOfTheLoggedInAuthor() {
		User author = new User();
		author.setUserId(1L);
		author.getRoles().add(new SimpleGrantedAuthority("ROLE_ADMIN"));
		User someoneElse = new User();
		someoneElse.setUserId(2L);
		Oauth2AuthenticatedFeed own = new Oauth2AuthenticatedFeed();
		own.setFeedId(21L);
		own.setProviderId("bluesky");
		own.setUser(author);
		Oauth2AuthenticatedFeed notOwn = new Oauth2AuthenticatedFeed();
		notOwn.setFeedId(22L);
		notOwn.setProviderId("bluesky");
		notOwn.setUser(someoneElse);
		ExternalFeedContent sent = new ExternalFeedContent();
		ExternalFeedManagerImpl manager = spy(this.manager);
		lenient().doReturn(true).when(manager).canPost(any());
		lenient().doReturn(sent).when(manager).crosspost(any(), any(), any(), any(), any(), any(PropertyValues.class));
		MockHttpServletRequest request = new MockHttpServletRequest();

		try {
			SecurityContextHolder.getContext().setAuthentication(
					new TestingAuthenticationToken(author, null));
			assertSame(sent, manager.crosspost(own, "title", "https://example.com/post", null, null, request).get());
			assertTrue(manager.crosspost(notOwn, "title", "https://example.com/post", null, null, request).isEmpty());

			SecurityContextHolder.clearContext();
			assertTrue(manager.crosspost(own, "title", "https://example.com/post", null, null, request).isEmpty());
		} finally {
			SecurityContextHolder.clearContext();
		}

		verify(manager, times(1)).crosspost(any(), any(), any(), any(), any(), any(PropertyValues.class));
		verify(manager, never()).canPost(notOwn);
	}

}
