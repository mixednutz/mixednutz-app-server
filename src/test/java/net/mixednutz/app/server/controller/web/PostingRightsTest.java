package net.mixednutz.app.server.controller.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import net.mixednutz.api.model.IPost;
import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth2AuthenticatedFeed;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.post.journal.Journal;
import net.mixednutz.app.server.manager.ExternalFeedManager;
import net.mixednutz.app.server.repository.ExternalFeedRepository;
import net.mixednutz.app.server.repository.JournalRepository;

/**
 * Hand-made requests from someone who doesn't see the buttons
 */
@ExtendWith(MockitoExtension.class)
public class PostingRightsTest {
	
	private static final Long FEED_ID = 21L;
	
	@Mock
	private ExternalFeedRepository externalFeedRepository;
	
	@Mock
	private ExternalFeedManager externalFeedManager;
	
	@InjectMocks
	private ExternalContentController externalContentController;
	
	@Mock
	private JournalRepository journalRepository;
	
	@InjectMocks
	private JournalController journalController;
	
	@Test
	public void visitorCantPostToAConnectedAccount() {
		assertThrows(AuthenticationCredentialsNotFoundException.class, () -> postToFeed(null));
		
		verifyNoInteractions(externalFeedRepository, externalFeedManager);
	}
	
	@Test
	public void memberCantPostToSomeoneElsesAccount() {
		when(externalFeedRepository.findById(FEED_ID)).thenReturn(Optional.of(feedOf(user(1L))));
		
		assertThrows(AccessDeniedException.class, () -> postToFeed(user(2L, "ROLE_USER")));
		
		verifyNoInteractions(externalFeedManager);
	}
	
	@Test
	public void memberCantPostThroughTheSitesBotWithTheirOwnConnection() {
		when(externalFeedRepository.findById(FEED_ID)).thenReturn(Optional.of(feedOf(user(2L))));
		
		assertThrows(AccessDeniedException.class, () -> postToFeed(user(2L, "ROLE_USER")));
		
		verifyNoInteractions(externalFeedManager);
	}
	
	@Test
	public void authorCanPostToTheirAccount() {
		AbstractFeed feed = feedOf(user(1L));
		IPost post = mock(IPost.class);
		when(externalFeedRepository.findById(FEED_ID)).thenReturn(Optional.of(feed));
		when(externalFeedManager.instantiatePost(feed)).thenReturn(Optional.of(post));
		
		assertEquals("redirect:/main#21", postToFeed(user(1L, "ROLE_ADMIN")));
		
		verify(externalFeedManager).post(feed, post);
	}
	
	@Test
	public void memberWithoutTheRoleCantPostAJournal() {
		assertThrows(AccessDeniedException.class, () -> journalController.saveNew(new Journal(), 
				null, null, new Long[] {FEED_ID}, "", false, null, user(2L, "ROLE_USER"), null, null, null));
		
		verify(journalRepository, never()).save(any());
		verifyNoInteractions(externalFeedManager);
	}
	
	private String postToFeed(User user) {
		return externalContentController.postNew(
				new ExternalContentController.ExternalContentComposeForm(), FEED_ID, 
				user, null, null, new MockHttpServletRequest());
	}
	
	private AbstractFeed feedOf(User owner) {
		Oauth2AuthenticatedFeed feed = new Oauth2AuthenticatedFeed();
		feed.setFeedId(FEED_ID);
		feed.setUser(owner);
		return feed;
	}
	
	private User user(Long id, String... roles) {
		User user = new User();
		user.setUserId(id);
		user.setUsername("user"+id);
		for (String role: roles) {
			user.getRoles().add(new SimpleGrantedAuthority(role));
		}
		return user;
	}

}
