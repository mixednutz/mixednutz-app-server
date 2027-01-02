package net.mixednutz.app.server.manager.impl;

import static net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials.OAUTH1;
import static net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials.OAUTH2;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.servlet.http.HttpServletRequest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.MutablePropertyValues;
import org.springframework.beans.PropertyValues;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.bind.ServletRequestParameterPropertyValues;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.util.UriComponentsBuilder;

import net.mixednutz.api.client.MixednutzClient;
import net.mixednutz.api.client.PostClient;
import net.mixednutz.api.client.RoleClient;
import net.mixednutz.api.client.TimelineClient;
import net.mixednutz.api.client.UserClient;
import net.mixednutz.api.core.model.PageBuilder;
import net.mixednutz.api.model.IExternalRole;
import net.mixednutz.api.model.INetworkInfoSmall;
import net.mixednutz.api.model.IPage;
import net.mixednutz.api.model.IPageRequest;
import net.mixednutz.api.model.IPageRequest.Direction;
import net.mixednutz.api.model.IPost;
import net.mixednutz.api.model.ITimelineElement;
import net.mixednutz.api.model.IUserSmall;
import net.mixednutz.api.provider.ApiProvider;
import net.mixednutz.api.provider.IOauth1Credentials;
import net.mixednutz.api.provider.IOauth2Credentials;
import net.mixednutz.app.server.ApiProviderRegistry;
import net.mixednutz.app.server.entity.ExternalCredentials.ExternalAccountCredentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth2Credentials;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ExternalFeedTimelineElement;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth2AuthenticatedFeed;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.VisibilityType;
import net.mixednutz.app.server.manager.ExternalAccountCredentialsManager;
import net.mixednutz.app.server.manager.ExternalFeedManager;
import net.mixednutz.app.server.repository.ExternalFeedContentRepository;
import net.mixednutz.app.server.repository.ExternalFeedRepository;
import net.mixednutz.app.server.repository.ExternalFeedTimelineElementRepository;
import net.mixednutz.app.server.security.PostPermissions;

@Service
@Transactional
public class ExternalFeedManagerImpl implements ExternalFeedManager {
	
	private static final Logger LOG = LoggerFactory.getLogger(ExternalFeedManagerImpl.class);

	@Autowired
	private ExternalFeedRepository externalFeedRepository;
	
	@Autowired
	private ExternalFeedTimelineElementRepository externalFeedTimelineElementRepository;
	
	@Autowired
	private ExternalFeedContentRepository externalFeedContentRepository;
	
	@Autowired
	private ApiProviderRegistry apiProviderRegistry;
	
	@Autowired
	private ExternalAccountCredentialsManager externalAccountCredentialsManager;
	
	@Autowired
	private CacheManager cacheManager;
	
	/**
	 * Stored timelines, read by the timeline pages. Cleared when a poll stores
	 * new items, or the pages' "new items" checks keep getting the cached
	 * answer from before the poll.
	 */
	static final String[] TIMELINE_CACHES = {"externalHomeFeed", "externalUserFeed", "externalUserFeeds"};
			
	public Map<INetworkInfoSmall, List<AbstractFeed>> feedsForUser(User user) {
		final Map<String, List<AbstractFeed>> map = collate(externalFeedRepository.findByUser(user));
		final Map<INetworkInfoSmall, List<AbstractFeed>> newMap = new LinkedHashMap<>();
		for (Entry<String, List<AbstractFeed>> entry: map.entrySet()) {
			ApiProvider<?, ?> provider = apiProviderRegistry.getSocialNetworkClient(entry.getKey());
			if (provider!=null) {
				newMap.put(provider.getNetworkInfo(), entry.getValue());
			} else {
				LOG.warn("Unable to find provider for {}", entry.getKey());
			}
			
		}
		return newMap;
	}

	@Override
	public Map<INetworkInfoSmall, List<AbstractFeed>> feedsForUserVisibleToWorld(User user) {
		final Map<String, List<AbstractFeed>> map = collate(
				externalFeedRepository.findByUserAndVisibilityIn(user, 
						Collections.singleton(VisibilityType.WORLD)));
		final Map<INetworkInfoSmall, List<AbstractFeed>> newMap = new LinkedHashMap<>();
		for (Entry<String, List<AbstractFeed>> entry: map.entrySet()) {
			ApiProvider<?, ?> provider = apiProviderRegistry.getSocialNetworkClient(entry.getKey());
			newMap.put(provider.getNetworkInfo(), entry.getValue());
		}
		return newMap;
	}

	private Map<String, List<AbstractFeed>> collate(Iterable<AbstractFeed> feeds) {
		final Map<String, List<AbstractFeed>> map = new LinkedHashMap<>();
		for (AbstractFeed feed: feeds) {
			String providerId = feed.getProviderId();
			if (!map.containsKey(providerId)) {
				map.put(providerId, new ArrayList<AbstractFeed>());
			}
			map.get(providerId).add(feed);
		}
		return map;
	}
	
	@Cacheable(value="externalHomeFeed", condition="#paging!=null and #paging.start!=null",
			key="T(net.mixednutz.app.server.manager.impl.ExternalFeedManagerImpl).getTimelineHash(#feed, #hashtag, #paging, T(net.mixednutz.app.server.entity.ExternalFeedContent.TimelineType).HOME)")
	public IPage<? extends ITimelineElement,Instant> getTimeline(AbstractFeed feed, 
			String hashtag, IPageRequest<String> paging) {
		return this.getTimelineInternal(feed, hashtag, 
				ExternalFeedContent.TimelineType.HOME, paging);
	}
	
	@Cacheable(value="externalUserFeed", condition="#paging!=null and #paging.start!=null",
			key="T(net.mixednutz.app.server.manager.impl.ExternalFeedManagerImpl).getTimelineHash(#feed, #hashtag, #paging, T(net.mixednutz.app.server.entity.ExternalFeedContent.TimelineType).USER)")
	public IPage<? extends ITimelineElement, Instant> getUserTimeline(AbstractFeed feed, String hashtag,
			IPageRequest<String> paging) {
		return this.getTimelineInternal(feed, hashtag, 
				ExternalFeedContent.TimelineType.USER, paging);
	}

	@Cacheable(value="externalUserFeeds", condition="#paging!=null and #paging.start!=null",
			key="T(net.mixednutz.app.server.manager.impl.ExternalFeedManagerImpl).getTimelineHash(#feeds, #hashtag, #paging, T(net.mixednutz.app.server.entity.ExternalFeedContent.TimelineType).USER)")
	public IPage<? extends ITimelineElement, Instant> getUserTimeline(Iterable<AbstractFeed> feeds, String hashtag,
			IPageRequest<String> paging) {
		return this.getTimelineInternal(feeds, hashtag, 
				ExternalFeedContent.TimelineType.USER, paging);
	}

	protected IPage<? extends ITimelineElement,Instant> getTimelineInternal(AbstractFeed feed, 
			String hashtag, ExternalFeedContent.TimelineType timelineType, IPageRequest<String> paging) {
					
		final net.mixednutz.api.core.model.PageRequest<Instant> pageRequest = net.mixednutz.api.core.model.PageRequest
				.convert(paging, Instant.class, (str) -> {
					return ZonedDateTime.parse(str).toInstant();
				});
		List<ExternalFeedContent> contents = findStoredContent(feed, timelineType, pageRequest);
		if (timelineType==ExternalFeedContent.TimelineType.HOME) {
			// The account's own posts belong to its home timeline too, but a post
			// is stored once per feed and the user timeline's poll marks it USER
			contents = newestFirst(contents, 
					findStoredContent(feed, ExternalFeedContent.TimelineType.USER, pageRequest), 
					paging.getPageSize());
		}
		List<ExternalFeedTimelineElement> elements = new ArrayList<>();
		for (ExternalFeedContent content: contents) {
			elements.add(content.getElement());
		}
		
		return new PageBuilder<ExternalFeedTimelineElement, Instant>()
			.setItems(elements)
			.setPageRequest(pageRequest)
			.setTokenCallback((item) -> {
					return item.getProviderPostedOnDate().toInstant();
				})
			.build();
	}
	
	private List<ExternalFeedContent> findStoredContent(AbstractFeed feed, 
			ExternalFeedContent.TimelineType timelineType, 
			net.mixednutz.api.core.model.PageRequest<Instant> pageRequest) {
		final PageRequest limit = PageRequest.of(0, pageRequest.getPageSize());
		if (pageRequest.getStart()==null) {
			return externalFeedContentRepository.findTimeline(feed.getFeedId(), timelineType, limit);
		}
		final ZonedDateTime start = pageRequest.getStart().atZone(ZoneId.systemDefault());
		if (pageRequest.getDirection()==Direction.LESS_THAN) {
			return externalFeedContentRepository.findTimelineMore(feed.getFeedId(), timelineType, start, limit);
		}
		return externalFeedContentRepository.findTimelineSince(feed.getFeedId(), timelineType, start, limit);
	}
	
	/**
	 * Merges two lists that are each sorted newest first and limited to pageSize.
	 */
	private static List<ExternalFeedContent> newestFirst(List<ExternalFeedContent> contents, 
			List<ExternalFeedContent> moreContents, int pageSize) {
		final List<ExternalFeedContent> merged = new ArrayList<>(contents);
		merged.addAll(moreContents);
		merged.sort(Comparator.comparing(
				(ExternalFeedContent content) -> content.getElement().getProviderPostedOnDate(),
				Comparator.nullsFirst(Comparator.naturalOrder())).reversed());
		return merged.size()>pageSize ? merged.subList(0, pageSize) : merged;
	}
	
	protected IPage<? extends ITimelineElement,Instant> getTimelineInternal(Iterable<AbstractFeed> feeds, 
			String hashtag, ExternalFeedContent.TimelineType timelineType, IPageRequest<String> paging) {
			
		final List<Long> feedIdList = new ArrayList<Long>();
		for (AbstractFeed feed: feeds) {
			if (!VisibilityType.PRIVATE.equals(feed.getVisibility())) {
				feedIdList.add(feed.getFeedId());
			}
		}
		final Long[] feedIdArray = new Long[feedIdList.size()];
		feedIdList.toArray(feedIdArray);
				
		List<ExternalFeedContent> contents = null;
		final net.mixednutz.api.core.model.PageRequest<Instant> pageRequest = net.mixednutz.api.core.model.PageRequest
				.convert(paging, Instant.class, (str) -> {
					return ZonedDateTime.parse(str).toInstant();
				});
		if (paging.getStart()==null) {
			contents = externalFeedContentRepository.findTimeline(feedIdArray, 
					timelineType, PageRequest.of(0, paging.getPageSize()));
		} else {
			ZonedDateTime start = pageRequest.getStart().atZone(ZoneId.systemDefault());
			if (paging.getDirection()==Direction.LESS_THAN) {
				contents = externalFeedContentRepository.findTimelineMore(feedIdArray, 
						timelineType, start, PageRequest.of(0, paging.getPageSize()));
			} else {
				contents = externalFeedContentRepository.findTimelineSince(feedIdArray, 
						timelineType, start, PageRequest.of(0, paging.getPageSize()));
			}
		}
		List<ExternalFeedTimelineElement> elements = new ArrayList<>();
		for (ExternalFeedContent content: contents) {
			elements.add(content.getElement());
		}
		
		return new PageBuilder<ExternalFeedTimelineElement, Instant>()
			.setItems(elements)
			.setPageRequest(pageRequest)
			.setTrimToPageSize(true)
			.setReSortComparator(new Comparator<ExternalFeedTimelineElement>(){
				@Override
				public int compare(ExternalFeedTimelineElement o1, ExternalFeedTimelineElement o2) {
					return -o1.getProviderPostedOnDate().compareTo(o2.getProviderPostedOnDate());
				}})
			.setTokenCallback((item)->item.getProviderPostedOnDate().toInstant())
			.build();
	}

	/**
	 * Cache key for a stored timeline page. Exact, not a hash: an added-up int
	 * could give two requests the same key, and the direction (newer vs. older
	 * than the start) has to be part of it.
	 */
	public static String getTimelineHash(AbstractFeed feed, String hashtag, IPageRequest<Object> paging,
			ExternalFeedContent.TimelineType timelineType) {
		return timelineKey(String.valueOf(feed.getFeedId()), hashtag, paging, timelineType);
	}
	
	public static String getTimelineHash(Iterable<AbstractFeed> feeds, String hashtag, IPageRequest<Object> paging,
			ExternalFeedContent.TimelineType timelineType) {
		StringBuilder feedIds = new StringBuilder();
		for (AbstractFeed feed: feeds) {
			feedIds.append(feed.getFeedId()).append(',');
		}
		return timelineKey(feedIds.toString(), hashtag, paging, timelineType);
	}
	
	private static String timelineKey(String feedIds, String hashtag, IPageRequest<Object> paging,
			ExternalFeedContent.TimelineType timelineType) {
		String page = paging==null ? "-" 
				: paging.getStart()+"|"+paging.getPageSize()+"|"+paging.getDirection();
		return timelineType+"|"+feedIds+"|"+hashtag+"|"+page;
	}
	
	/**
	 * Clears the stored-timeline caches once the current transaction commits
	 * (right away without one), so a page can't re-cache the old answer
	 * before the new items are visible.
	 */
	protected void clearTimelineCachesAfterCommit() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					clearTimelineCaches();
				}
			});
		} else {
			clearTimelineCaches();
		}
	}
	
	private void clearTimelineCaches() {
		for (String name: TIMELINE_CACHES) {
			Cache cache = cacheManager.getCache(name);
			if (cache!=null) {
				cache.clear();
			}
		}
	}
	
	@SuppressWarnings("unchecked")
	private <Api, Credentials> ApiProvider<Api, Credentials> getProvider(ExternalAccountCredentials creds, 
			Class<Api> apiClass, Class<Credentials> credentialsClass) {
		return (ApiProvider<Api, Credentials>) apiProviderRegistry
				.getSocialNetworkClient(creds.getProviderId());
	}
	
	/**
	 * The provider for reading a feed's timeline, or null (with a WARN) when
	 * the feed can't be read: no provider, or credentials of a type the
	 * provider doesn't take, such as a feed connected before its provider
	 * switched from OAuth1 to OAuth2. Reconnecting the feed fixes the latter.
	 */
	private <Credentials> ApiProvider<MixednutzClient, Credentials> getTimelineProvider(
			AbstractFeed feed, ExternalAccountCredentials creds, Class<Credentials> credentialsClass) {
		ApiProvider<MixednutzClient, Credentials> provider = 
				getProvider(creds, MixednutzClient.class, credentialsClass);
		if (provider==null) {
			LOG.warn("Provider for {} not found",creds.getProviderId());
			return null;
		}
		if (!provider.getCredentialsInterface().isInstance(creds)) {
			LOG.warn("{} Feed {} has {} credentials, but the provider needs {}. Skipping it until it is reconnected.",
					feed.getProviderId(), feed.getFeedId(), creds.getClass().getSimpleName(), 
					provider.getCredentialsInterface().getSimpleName());
			return null;
		}
		return provider;
	}
	
	@SuppressWarnings("unchecked" )
	private <Token> TimelineClient<Token> getTimelineClient(MixednutzClient api, Class<Token> tokenClass) {
		return (TimelineClient<Token>) api.getTimelineClient();
	}
	
	@SuppressWarnings("unchecked" )
	private <Token> UserClient<Token> getUserClient(MixednutzClient api, Class<Token> tokenClass) {
		return (UserClient<Token>) api.getUserClient();
	}
	
	
	
	protected IPage<? extends ITimelineElement,Object> loadLiveTimeline(AbstractFeed feed, 
			String hashtag, IPageRequest<String> paging) {
		if (OAUTH1.equals(feed.getType())) {
			return getOauth1Timeline((Oauth1AuthenticatedFeed)feed, hashtag, paging,
					new GetLiveTimelineCallback());
		} else if (OAUTH2.equals(feed.getType())) {
			return getOauth2Timeline((Oauth2AuthenticatedFeed)feed, hashtag, paging,
					new GetLiveTimelineCallback());
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected IPage<? extends ITimelineElement,Object> loadLiveUserTimeline(AbstractFeed feed, 
			String hashtag, IPageRequest<String> paging) {
		if (OAUTH1.equals(feed.getType())) {
			return getOauth1Timeline((Oauth1AuthenticatedFeed)feed, hashtag, paging,
					new GetLiveUserTimelineCallback());
		} else if (OAUTH2.equals(feed.getType())) {
			return getOauth2Timeline((Oauth2AuthenticatedFeed)feed, hashtag, paging,
					new GetLiveUserTimelineCallback());
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected IPage<? extends ITimelineElement,Object> pollLiveTimeline(AbstractFeed feed) {
		if (OAUTH1.equals(feed.getType())) {
			return pollOauth1Timeline((Oauth1AuthenticatedFeed)feed,
					new PollLiveTimelineCallback());
		} else if (OAUTH2.equals(feed.getType())) {
			return pollOauth2Timeline((Oauth2AuthenticatedFeed)feed,
					new PollLiveTimelineCallback());
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected IPage<? extends ITimelineElement,Object> pollLiveUserTimeline(AbstractFeed feed) {
		if (OAUTH1.equals(feed.getType())) {
			return pollOauth1Timeline((Oauth1AuthenticatedFeed)feed,
					new PollLiveUserTimelineCallback());
		} else if (OAUTH2.equals(feed.getType())) {
			return pollOauth2Timeline((Oauth2AuthenticatedFeed)feed,
					new PollLiveUserTimelineCallback());
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected void saveTimeline(AbstractFeed feed,
			IPage<? extends ITimelineElement,Object> timeline,
			ExternalFeedContent.TimelineType timelineType) {
		for (ITimelineElement timelineElement: timeline.getItems()) {
			ExternalFeedContent content = new ExternalFeedContent(feed,
					externalFeedTimelineElementRepository.save(
							new ExternalFeedTimelineElement(timelineElement)), 
					timelineType);
			if (timelineType==ExternalFeedContent.TimelineType.HOME && isStoredAsUser(content)) {
				// Saving it as HOME would take it off the user timeline
				continue;
			}
			externalFeedContentRepository.save(content);
		}
		if (!timeline.getItems().isEmpty()) {
			clearTimelineCachesAfterCommit();
		}
	}
	
	private boolean isStoredAsUser(ExternalFeedContent content) {
		return externalFeedContentRepository.findById(content.getId())
				.filter((stored) -> stored.getType()==ExternalFeedContent.TimelineType.USER)
				.isPresent();
	}
	
	public IPage<? extends ITimelineElement,Object> pollTimeline(AbstractFeed feed) {
		//Get Live Content
		ZonedDateTime crawledTime = ZonedDateTime.now();
		
		IPage<? extends ITimelineElement,Object> timeline =
				pollLiveTimeline(feed);
		
		//Save Live Content
		feed.setLastCrawled(crawledTime);
		
		if (timeline!=null) {
			saveTimeline(feed, timeline, ExternalFeedContent.TimelineType.HOME);
			
			if (!timeline.getItems().isEmpty()) {
				feed.setLastCrawledHomeTimelineKey(timeline.getNextPage().getStart().toString());
			}
		}	
		
		return timeline;
	}
	
	public IPage<? extends ITimelineElement,Object> pollTimeline(AbstractFeed feed, 
			IPageRequest<String> paging) {
		//Get Live Content
		ZonedDateTime crawledTime = ZonedDateTime.now();
		
		IPage<? extends ITimelineElement,Object> timeline =
				loadLiveTimeline(feed, null, paging);
		
		//Save Live Content
		feed.setLastCrawled(crawledTime);
		
		if (timeline!=null) {
			saveTimeline(feed, timeline, ExternalFeedContent.TimelineType.HOME);
			
			if (!timeline.getItems().isEmpty()) {
				feed.setLastCrawledHomeTimelineKey(timeline.getNextPage().getStart().toString());
			}
		}
				
		return timeline;
	}
	
	@Override
	public IPage<? extends ITimelineElement, Object> pollUserTimeline(AbstractFeed feed) {
		//Get Live Content
		ZonedDateTime crawledTime = ZonedDateTime.now();
		
		IPage<? extends ITimelineElement,Object> timeline =
				pollLiveUserTimeline(feed);
		
		//Save Live Content
		feed.setLastCrawled(crawledTime);
		
		if (timeline!=null) {
			saveTimeline(feed, timeline, ExternalFeedContent.TimelineType.USER);
			
			if (!timeline.getItems().isEmpty()) {
				feed.setLastCrawledUserTimelineKey(timeline.getNextPage().getStart().toString());
			}
			
		}
		
		return timeline;
	}

	@Override
	public IPage<? extends ITimelineElement, Object> pollUserTimeline(AbstractFeed feed, IPageRequest<String> paging) {
		//Get Live Content
		ZonedDateTime crawledTime = ZonedDateTime.now();
		
		IPage<? extends ITimelineElement,Object> timeline =
				loadLiveUserTimeline(feed, null, paging);
		
		//Save Live Content
		feed.setLastCrawled(crawledTime);
		
		if (timeline!=null) {
			saveTimeline(feed, timeline, ExternalFeedContent.TimelineType.USER);
			
			if (!timeline.getItems().isEmpty()) {
				feed.setLastCrawledUserTimelineKey(timeline.getNextPage().getStart().toString());
			}
		}
		
		return timeline;
	}
	
	@SuppressWarnings("unchecked")
	@Override
	public <P extends IPost> Optional<P> instantiatePost(AbstractFeed feed) {
		if (OAUTH1.equals(feed.getType())) {
			return instantiatePost((Oauth1AuthenticatedFeed)feed, (api) -> {
				if (api.getPostClient()!=null) {
					return Optional.of((P)api.getPostClient().create());
				}
				return Optional.empty();
			});
		} else if (OAUTH2.equals(feed.getType())) {
			return instantiatePost((Oauth2AuthenticatedFeed)feed, (api) -> {
				if (api.getPostClient()!=null) {
					return Optional.ofNullable((P)api.getPostClient().create());
				}
				return Optional.empty();
			});
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	public <P extends IPost> ITimelineElement post(AbstractFeed feed, P post) {
		return withPostClient(feed, postClient->postClient.postToTimeline(post));
	}
		
	@Override
	public Optional<ExternalFeedContent> crosspost(AbstractFeed feed, 
			String text, String url, String[] tags, ExternalFeedContent inReplyTo, 
			HttpServletRequest request) {
		if (request!=null && !PostPermissions.canPostTo(currentUser(), feed)) {
			// The feed IDs come from the form, so they can be anyone's
			LOG.warn("Not crossposting {} to feed {}, because the logged in user doesn't own it or may not post", 
					url, feed.getFeedId());
			return Optional.empty();
		}
		if (request!=null && canPost(feed)) {
			ExternalFeedContent content = crosspost(feed, text, url, tags, inReplyTo,
					new ServletRequestParameterPropertyValues(request));
			if (content!=null) {
				return Optional.of(content);
			}
		}
		return Optional.empty();
	}
	
	@Override
	public Optional<ExternalFeedContent> crosspost(AbstractFeed feed, 
			String text, String url, String[] tags, ExternalFeedContent inReplyTo, 
			Map<String,Object> additionalValues) {
		if (additionalValues!=null) {
			ExternalFeedContent content = crosspost(feed, text, url, tags, inReplyTo,
					new MutablePropertyValues(additionalValues));
			if (content!=null) {
				return Optional.of(content);
			}
		}
		return Optional.empty();
	}
	
	protected ExternalFeedContent crosspost(AbstractFeed feed, String text, 
			String url, String[] tags, ExternalFeedContent inReplyTo, PropertyValues additionalValues) {
		IPost ipost = instantiatePost(feed)
				.orElseThrow(() -> new IllegalArgumentException("Feed doesn't support posting"));
		
		//Copy Request into post
		if (additionalValues!=null) {
			final WebDataBinder binder = new WebDataBinder(ipost);
			binder.bind(additionalValues);
		}
		
		if (url!=null) {
			url = UriComponentsBuilder
				.fromUriString(url)
				.queryParam("utm_source",feed.getProviderId())
				.queryParam("utm_medium","social")
				.queryParam("utm_campaign","crosspost")
				.build().toUriString();
		}
		
		ipost.setText(text);
		ipost.setUrl(url);
		ipost.setTags(tags);
		if (inReplyTo!=null) {
			ipost.setInReplyTo(inReplyTo.getElement().getReference());
		}
		
		ITimelineElement timelineElement = post(feed, ipost);
		
		if (timelineElement!=null) {
			ExternalFeedTimelineElement persisted = externalFeedTimelineElementRepository.save(
					new ExternalFeedTimelineElement(timelineElement));
			if (persisted!=null) {
				ExternalFeedContent content = new ExternalFeedContent(feed, persisted, 
						ExternalFeedContent.TimelineType.CROSSPOST);
				return externalFeedContentRepository.save(content);
			}
		}
		return null;
	}

	@Override
	public Map<String, Object> referenceData(AbstractFeed feed) {
		return withPostClient(feed, client->client.referenceDataForPosting());
	}
	
	@Cacheable(value="externalListsAvailable")
	@Override
	public List<? extends IExternalRole> getExternalLists(AbstractFeed feed) {
		return withRoleClient(feed, client->{
			if (client.hasRoles()) {
				return client.getAvailableRoles();
			}
			return Collections.emptyList();
		});
	}
	
	@Cacheable(value="externalListsAssigned")
	@Override
	public List<? extends IExternalRole> getExternalListsUserIsOn(AbstractFeed feed) {
		return withRoleClient(feed, client->{
			if (client.hasRoles()) {
				return client.getRolesAssigned();
			}
			return Collections.emptyList();
		});
	}


	@Override
	public Map<AbstractFeed, List<? extends IExternalRole>> getExternalVisibility(List<AbstractFeed> feeds, String[] externalListIdArray) {
		//getExternalLists ensures a live list of available feed roles
		List<String> externaListIdList = Arrays.asList(externalListIdArray);
		
		return feeds.stream()
			.collect(Collectors.toMap(Function.identity(), feed->getExternalLists(feed).stream()
					.filter(role->externaListIdList.contains(role.getId()))
					.collect(Collectors.toList())));
	}

	protected IPage<? extends ITimelineElement, Object> getOauth1Timeline(
			Oauth1AuthenticatedFeed feed, String hashtag, IPageRequest<String> prevPage,
			GetTimelineCallback callback) {
		Oauth1Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);
		
		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
				this.getTimelineProvider(feed, creds, IOauth1Credentials.class);
		if (provider==null) {
			return null;
		}
		
		MixednutzClient api = provider.getApi(creds);
		IUserSmall user = api.getUserClient().getUser();
		if (user.isPrivate()) {
			feed.setVisibility(VisibilityType.PRIVATE);
			return null;
			//TODO  If private maybe we should consider deleting everything we have saved
		}
		
		//TODO add in hashtag for search
		
		IPage<? extends ITimelineElement, Object> page;
		if (prevPage!=null) {
			LOG.debug("Querying {}. Start:{} PageSize:{}", new Object[]{
					feed.getProviderId(), prevPage.getStart(), prevPage.getPageSize()});
			page = callback.getTimelineStringToken(api, prevPage);
		} else {
			LOG.debug("Querying {}. No bounds", feed.getProviderId());
			page = callback.getTimeline(api);
		}
		
		return page;
	}
	
	protected IPage<? extends ITimelineElement, Object> getOauth2Timeline(
			Oauth2AuthenticatedFeed feed, String hashtag, IPageRequest<String> prevPage,
			GetTimelineCallback callback) {
		Oauth2Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
				this.getTimelineProvider(feed, creds, IOauth2Credentials.class);
		if (provider==null) {
			return null;
		}
		
		MixednutzClient api = provider.getApi(creds);
		IUserSmall user = api.getUserClient().getUser();
		if (user.isPrivate()) {
			feed.setVisibility(VisibilityType.PRIVATE);
			return null;
			//TODO  If private maybe we should consider deleting everything we have saved
		}
		//TODO add in hashtag for search

		
		IPage<? extends ITimelineElement, Object> page;
		if (prevPage!=null) {
			LOG.debug("Querying {}. Start:{} PageSize:{}", new Object[]{
					feed.getProviderId(), prevPage.getStart(), prevPage.getPageSize()});
			page = callback.getTimelineStringToken(api, prevPage);
		} else {
			LOG.debug("Querying {}. No bounds", feed.getProviderId());
			page = callback.getTimeline(api);
		}
		
		return page;
	}
	
	protected IPage<? extends ITimelineElement, Object> pollOauth1Timeline(
			Oauth1AuthenticatedFeed feed, PollTimelineCallback callback) {
		Oauth1Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
				this.getTimelineProvider(feed, creds, IOauth1Credentials.class);
		if (provider==null) {
			return null;
		}
		
		MixednutzClient api = provider.getApi(creds);
		if (api.getUserClient()==null) {
			return null;
		}
		IUserSmall user = api.getUserClient().getUser();
		if (user.isPrivate()) {
			feed.setVisibility(VisibilityType.PRIVATE);
			return null;
			//TODO  If private maybe we should consider deleting everything we have saved
		}
		
		IPageRequest<String> pagination = 
				callback.getTimelinePollRequest(api, callback.getLastCrawledKey(feed));
		
		IPage<? extends ITimelineElement, Object> page;
		if (pagination!=null) {
			LOG.debug("Querying {}. Start:{} PageSize:{}", new Object[]{
					feed.getProviderId(), pagination.getStart(), pagination.getPageSize()});
			page = callback.getTimelineStringToken(api, pagination);
		} else {
			LOG.debug("Querying {}. No bounds", feed.getProviderId());
			page = callback.getTimeline(api);
		}
		
		return page;
	}
	
	protected IPage<? extends ITimelineElement, Object> pollOauth2Timeline(
			Oauth2AuthenticatedFeed feed, PollTimelineCallback callback) {
		Oauth2Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
				this.getTimelineProvider(feed, creds, IOauth2Credentials.class);
		if (provider==null) {
			return null;
		}
		
		MixednutzClient api = provider.getApi(creds);
		if (api.getUserClient()==null) {
			return null;
		}
		IUserSmall user = api.getUserClient().getUser();
		if (user.isPrivate()) {
			feed.setVisibility(VisibilityType.PRIVATE);
			return null;
			//TODO  If private maybe we should consider deleting everything we have saved
		}
		
		IPageRequest<String> pagination = 
				callback.getTimelinePollRequest(api, callback.getLastCrawledKey(feed));

		IPage<? extends ITimelineElement, Object> page;
		if (pagination!=null) {
			LOG.debug("Querying {}. Start:{} PageSize:{}", new Object[]{
					feed.getProviderId(), pagination.getStart(), pagination.getPageSize()});
			page = callback.getTimelineStringToken(api, pagination);
		} else {
			LOG.debug("Querying {}. No bounds", feed.getProviderId());
			page = callback.getTimeline(api);
		}
		
		return page;
	}
	
	private User currentUser() {
		Authentication auth = SecurityContextHolder.getContext().getAuthentication();
		return auth!=null && auth.getPrincipal() instanceof User ? (User) auth.getPrincipal() : null;
	}
	
	/**
	 * Does this feed's API support posting?
	 * 
	 * @param feed
	 * @return
	 */
	protected boolean canPost(AbstractFeed feed) {
		return withPostClient(feed, PostClient::canPost);
	}
	
	protected boolean hasRole(AbstractFeed feed) {
		return withRoleClient(feed, RoleClient::hasRoles);
	}
	
	protected <P extends IPost> Optional<P> instantiatePost(Oauth1AuthenticatedFeed feed, 
			Function<MixednutzClient, Optional<P>> function) {
		Oauth1Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth1Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		return function.apply(api);
	}
	
	protected <P extends IPost> Optional<P> instantiatePost(Oauth2AuthenticatedFeed feed, 
			Function<MixednutzClient, Optional<P>> function) {
		Oauth2Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth2Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		return function.apply(api);
	}
	
//	protected <P extends IPost> void postOauth1(Oauth1AuthenticatedFeed feed, P post, PostCallback callback) {
//		Oauth1Credentials creds = feed.getCredentials();
//		
//		//Ensure connection is up to date.
//		creds = externalAccountCredentialsManager.refresh(creds);
//
//		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
//				this.getProvider(creds, MixednutzClient.class, IOauth1Credentials.class);
//		
//		MixednutzClient api = provider.getApi(creds);
//		@SuppressWarnings("unchecked")
//		PostClient<P> postClient = (PostClient<P>) api.getPostClient();
//		if (postClient!=null) {
//			callback.post(api, postClient, post);
//		}
//	}
//	
//	protected <P extends IPost> void postOauth2(Oauth2AuthenticatedFeed feed, P post, PostCallback callback) {
//		Oauth2Credentials creds = feed.getCredentials();
//		
//		//Ensure connection is up to date.
//		creds = externalAccountCredentialsManager.refresh(creds);
//
//		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
//				this.getProvider(creds, MixednutzClient.class, IOauth2Credentials.class);
//		
//		MixednutzClient api = provider.getApi(creds);
//		@SuppressWarnings("unchecked")
//		PostClient<P> postClient = (PostClient<P>) api.getPostClient();
//		if (postClient!=null) {
//			callback.post(api, postClient, post);
//		}
//	}
	
		
	protected <P extends IPost> void consumeMixednutzClient(AbstractFeed feed,
			Consumer<MixednutzClient> consumer) {
		if (OAUTH1.equals(feed.getType())) {
			consumeMixednutzClient((Oauth1AuthenticatedFeed)feed, consumer);
		} else if (OAUTH2.equals(feed.getType())) {
			consumeMixednutzClient((Oauth2AuthenticatedFeed)feed, consumer);
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected <P extends IPost> void consumeMixednutzClient(Oauth1AuthenticatedFeed feed,
			Consumer<MixednutzClient> consumer) {
		Oauth1Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth1Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		consumer.accept(api);
	}
		
	protected <P extends IPost> void consumeMixednutzClient(Oauth2AuthenticatedFeed feed,
			Consumer<MixednutzClient> consumer) {
		Oauth2Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth2Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		consumer.accept(api);
	}
	
	protected <P extends IPost> void consumePostClient(AbstractFeed feed,
			Consumer<PostClient<P>> consumer) {
		consumeMixednutzClient(feed, (api)->{
			@SuppressWarnings("unchecked")
			PostClient<P> postClient = (PostClient<P>) api.getPostClient();
			if (postClient!=null) {
				consumer.accept(postClient);
			}
		});
	}
	
	protected <T> T withMixednutzClient(AbstractFeed feed,
			Function<MixednutzClient, T> function) {
		if (OAUTH1.equals(feed.getType())) {
			return withMixednutzClient((Oauth1AuthenticatedFeed)feed, function);
		} else if (OAUTH2.equals(feed.getType())) {
			return withMixednutzClient((Oauth2AuthenticatedFeed)feed, function);
		} else {
			throw new RuntimeException("Invalid feed type: "+feed.getType());
		}
	}
	
	protected <T> T withMixednutzClient(Oauth1AuthenticatedFeed feed,
			Function<MixednutzClient, T> function) {
		Oauth1Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth1Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth1Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		return function.apply(api);
	}
	
	protected <T> T withMixednutzClient(Oauth2AuthenticatedFeed feed,
			Function<MixednutzClient, T> function) {
		Oauth2Credentials creds = feed.getCredentials();
		
		//Ensure connection is up to date.
		creds = externalAccountCredentialsManager.refresh(creds);

		ApiProvider<MixednutzClient,IOauth2Credentials> provider = 
				this.getProvider(creds, MixednutzClient.class, IOauth2Credentials.class);
		
		MixednutzClient api = provider.getApi(creds);
		return function.apply(api);
	}
	
	protected <P extends IPost, T> T withPostClient(AbstractFeed feed, Function<PostClient<P>, T> function) {
		return withMixednutzClient(feed, (api)->{
			@SuppressWarnings("unchecked")
			PostClient<P> postClient = (PostClient<P>) api.getPostClient();
			if (postClient!=null) {
				return function.apply(postClient);
			}
			return null;
		});
	}
	
	protected <T> T withRoleClient(AbstractFeed feed, Function<RoleClient, T> function) {
		return withMixednutzClient(feed, (api)->{
			RoleClient roleClient = api.getRoleClient();
			if (roleClient!=null) {
				return function.apply(roleClient);
			}
			return null;
		});
	}
	
	
	@Override
	public List<String> getCompatibleFeedsForCrossposting(INetworkInfoSmall networkInfo) {
		return Arrays.asList(networkInfo.compatibleMimeTypes());
	}

	@Override
	public Map<INetworkInfoSmall, Collection<String>> getCompatibleFeedsForCrossposting() {
		final Map<INetworkInfoSmall, Collection<String>> mimeTypes = new LinkedHashMap<>();
		for (ApiProvider<?,?> provider: apiProviderRegistry.getProviders()) {
			INetworkInfoSmall key = provider.getNetworkInfo();
			mimeTypes.put(key, this.getCompatibleFeedsForCrossposting(key));
		}
		return mimeTypes;
	}
	
	public Map<String, INetworkInfoSmall> getProviders() {
		final Map<String, INetworkInfoSmall> map = new LinkedHashMap<>();
		for (ApiProvider<?,?> provider: apiProviderRegistry.getProviders()) {
			map.put(provider.getProviderId(), provider.getNetworkInfo());
		}
		return map;
	}
	
	interface GetTimelineCallback {
		IPage<? extends ITimelineElement, Object> getTimelineStringToken(
				MixednutzClient api, IPageRequest<String> prevPage);
		IPage<? extends ITimelineElement, Object> getTimeline(
				MixednutzClient api);
	}
	interface PollTimelineCallback extends GetTimelineCallback {
		IPageRequest<String> getTimelinePollRequest(
				MixednutzClient api, String start);
		String getLastCrawledKey(AbstractFeed feed);
	}	
	
	class GetLiveTimelineCallback implements GetTimelineCallback {

		@Override
		public IPage<? extends ITimelineElement, Object> getTimelineStringToken(MixednutzClient api,
				IPageRequest<String> prevPage) {
			return getTimelineClient(api, Object.class).getTimelineStringToken(prevPage);
		}

		@Override
		public IPage<? extends ITimelineElement, Object> getTimeline(MixednutzClient api) {
			return getTimelineClient(api, Object.class).getTimeline();
		}

	}
	
	class PollLiveTimelineCallback extends GetLiveTimelineCallback implements PollTimelineCallback {

		@Override
		public IPageRequest<String> getTimelinePollRequest(MixednutzClient api, String start) {
			return getTimelineClient(api, Object.class)
					.getTimelinePollRequest(start);
		}
		
		@Override
		public String getLastCrawledKey(AbstractFeed feed) {
			return feed.getLastCrawledHomeTimelineKey();
		}
		
	}
	
	class GetLiveUserTimelineCallback implements GetTimelineCallback {

		@Override
		public IPage<? extends ITimelineElement, Object> getTimelineStringToken(MixednutzClient api,
				IPageRequest<String> prevPage) {
			return getUserClient(api, Object.class).getUserTimelineStringToken(prevPage);
		}

		@Override
		public IPage<? extends ITimelineElement, Object> getTimeline(MixednutzClient api) {
			return getUserClient(api, Object.class).getUserTimeline();
		}
		
	}
	
	class PollLiveUserTimelineCallback extends GetLiveUserTimelineCallback implements PollTimelineCallback {

		@Override
		public IPageRequest<String> getTimelinePollRequest(MixednutzClient api, String start) {
			return getUserClient(api, Object.class)
					.getUserTimelinePollRequest(start);
		}
		
		@Override
		public String getLastCrawledKey(AbstractFeed feed) {
			return feed.getLastCrawledUserTimelineKey();
		}
	}
	
}
