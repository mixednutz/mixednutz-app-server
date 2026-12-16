package net.mixednutz.app.server.manager.impl;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import net.mixednutz.api.client.MixednutzClient;
import net.mixednutz.api.provider.ApiProvider;
import net.mixednutz.api.provider.IOauth2Credentials;
import net.mixednutz.app.server.ApiProviderRegistry;
import net.mixednutz.app.server.entity.ExternalCredentials.Oauth1Credentials;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth1AuthenticatedFeed;
import net.mixednutz.app.server.manager.ExternalAccountCredentialsManager;

@ExtendWith(MockitoExtension.class)
public class ExternalFeedManagerImplTest {

	@Mock
	private ApiProviderRegistry apiProviderRegistry;

	@Mock
	private ExternalAccountCredentialsManager externalAccountCredentialsManager;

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

}
