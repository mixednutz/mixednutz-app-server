package net.mixednutz.app.server.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.ExternalFeeds.Oauth2AuthenticatedFeed;
import net.mixednutz.app.server.entity.User;

public class PostPermissionsTest {
	
	@Test
	public void onlyPostersAndAdminsCanPost() {
		assertTrue(PostPermissions.canPost(user(1L, "ROLE_ADMIN")));
		assertTrue(PostPermissions.canPost(user(1L, "ROLE_CAN_POST")));
		assertFalse(PostPermissions.canPost(user(1L, "ROLE_USER")));
		assertFalse(PostPermissions.canPost(user(1L)));
		assertFalse(PostPermissions.canPost(null));
	}
	
	@Test
	public void feedBelongsToWhoConnectedIt() {
		// Not the same object, as when one comes from the session
		assertTrue(PostPermissions.ownsFeed(user(1L), feed(user(1L))));
		assertFalse(PostPermissions.ownsFeed(user(2L), feed(user(1L))));
		// Nor does being an admin make someone else's account yours
		assertFalse(PostPermissions.ownsFeed(user(2L, "ROLE_ADMIN"), feed(user(1L))));
	}
	
	@Test
	public void unknownOwnerIsNobody() {
		assertFalse(PostPermissions.ownsFeed(null, feed(user(1L))));
		assertFalse(PostPermissions.ownsFeed(user(1L), feed(null)));
		assertFalse(PostPermissions.ownsFeed(null, feed(null)));
		assertFalse(PostPermissions.ownsFeed(user(1L), null));
		// User.equals() would say yes
		assertFalse(PostPermissions.ownsFeed(user(null), feed(user(null))));
	}
	
	@Test
	public void sendingTakesTheRoleAndTheAccount() {
		assertTrue(PostPermissions.canPostTo(user(1L, "ROLE_ADMIN"), feed(user(1L))));
		// A member's own Discord connection posts through the site's bot
		assertFalse(PostPermissions.canPostTo(user(2L, "ROLE_USER"), feed(user(2L))));
		assertFalse(PostPermissions.canPostTo(user(2L, "ROLE_CAN_POST"), feed(user(1L))));
	}
	
	private User user(Long id, String... roles) {
		User user = new User();
		user.setUserId(id);
		for (String role: roles) {
			user.getRoles().add(new SimpleGrantedAuthority(role));
		}
		return user;
	}
	
	private AbstractFeed feed(User owner) {
		Oauth2AuthenticatedFeed feed = new Oauth2AuthenticatedFeed();
		feed.setFeedId(21L);
		feed.setUser(owner);
		return feed;
	}

}
