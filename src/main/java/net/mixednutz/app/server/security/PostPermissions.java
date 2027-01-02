package net.mixednutz.app.server.security;

import java.util.Objects;

import org.springframework.security.core.GrantedAuthority;

import net.mixednutz.app.server.entity.ExternalFeeds.AbstractFeed;
import net.mixednutz.app.server.entity.User;

/**
 * Who may post, and to which connected accounts. The templates only hide the
 * buttons, so these are checked again when a post is saved or sent.
 */
public final class PostPermissions {
	
	public static final String ROLE_CAN_POST = "ROLE_CAN_POST";
	public static final String ROLE_ADMIN = "ROLE_ADMIN";
	
	private PostPermissions() {
	}
	
	/**
	 * The same roles the post box on the timeline asks for
	 */
	public static boolean canPost(User user) {
		if (user==null) {
			return false;
		}
		for (GrantedAuthority authority: user.getAuthorities()) {
			if (ROLE_CAN_POST.equals(authority.getAuthority()) 
					|| ROLE_ADMIN.equals(authority.getAuthority())) {
				return true;
			}
		}
		return false;
	}
	
	/**
	 * Did this user connect this account? Compares the IDs, because 
	 * {@link User#equals(Object)} takes two users without an ID for the same one.
	 */
	public static boolean ownsFeed(User user, AbstractFeed feed) {
		return user!=null && user.getUserId()!=null 
				&& feed!=null && feed.getUser()!=null
				&& Objects.equals(user.getUserId(), feed.getUser().getUserId());
	}
	
	/**
	 * May this user send something to this connected account? Owning it isn't 
	 * enough: every Discord connection posts through the site's one bot, no 
	 * matter which member connected it.
	 */
	public static boolean canPostTo(User user, AbstractFeed feed) {
		return canPost(user) && ownsFeed(user, feed);
	}

}
