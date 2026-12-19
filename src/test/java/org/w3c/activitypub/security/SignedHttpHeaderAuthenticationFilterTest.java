package org.w3c.activitypub.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.net.URI;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.web.client.HttpClientErrorException;

import net.mixednutz.api.activitypub.client.ActivityPubClientManager;

/**
 * A remote server's signed request to /activitypub/** that can't be verified
 * gets a 401, not a 500.
 */
@ExtendWith(MockitoExtension.class)
public class SignedHttpHeaderAuthenticationFilterTest {

	private static final String KEY_ID = "https://remote.example/users/someone#main-key";

	@Mock
	private ActivityPubClientManager activityPubClientManager;

	private SignedHttpHeaderAuthenticationFilter filter;

	@BeforeEach
	public void setUp() {
		SignedHttpHeaderAuthenticationProvider provider = new SignedHttpHeaderAuthenticationProvider();
		provider.setActivityPubClientManager(activityPubClientManager);
		filter = new SignedHttpHeaderAuthenticationFilter(
				new AntPathRequestMatcher("/activitypub/**"), new ProviderManager(provider));
	}

	@AfterEach
	public void tearDown() {
		SecurityContextHolder.clearContext();
	}

	@Test
	public void signatureMissingAlgorithmIs401() throws Exception {
		// As a remote server sent in production (2026-12-13)
		MockHttpServletResponse response = post("keyId=\""+KEY_ID+"\","
				+ "headers=\"(request-target) host date\",signature=\"c2lnbmF0dXJl\"");

		assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
	}

	@Test
	public void unparseableSignatureIs401() throws Exception {
		MockHttpServletResponse response = post("not a signature, at all");

		assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
	}

	@Test
	public void actorNotFoundIs401() throws Exception {
		when(activityPubClientManager.getActor(any(URI.class)))
			.thenThrow(HttpClientErrorException.create(HttpStatus.NOT_FOUND, "Not Found", null, null, null));

		MockHttpServletResponse response = post("keyId=\""+KEY_ID+"\",algorithm=\"rsa-sha256\","
				+ "headers=\"(request-target) host date\",signature=\"c2lnbmF0dXJl\"");

		assertEquals(HttpStatus.UNAUTHORIZED.value(), response.getStatus());
	}

	@Test
	public void unsignedRequestPassesThrough() throws Exception {
		// Unchanged: public ActivityPub documents don't need a signature
		MockHttpServletRequest request = request();
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertEquals(HttpStatus.OK.value(), response.getStatus());
		assertNotNull(chain.getRequest(), "request continues down the chain");
	}

	private MockHttpServletResponse post(String signature) throws Exception {
		MockHttpServletRequest request = request();
		request.addHeader("Signature", signature);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertNull(chain.getRequest(), "rejected before reaching the inbox");
		return response;
	}

	private static MockHttpServletRequest request() {
		MockHttpServletRequest request = new MockHttpServletRequest("POST", "/activitypub/Writer/inbox");
		request.setServletPath("/activitypub/Writer/inbox");
		return request;
	}

}
