package net.mixednutz.app.server.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.mixednutz.api.bluesky.model.BlueskyPostElement;
import net.mixednutz.api.bluesky.model.BlueskyUser;

/**
 * The browser's timeline.js reads provider-specific fields (like Bluesky's
 * loginRequired) from "element" in the API's JSON for a stored feed item.
 */
public class ExternalFeedTimelineElementJsonTest {

	/** Like the ObjectMapper Spring MVC writes API responses with. */
	private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();

	@Test
	public void storedItemExposesProviderFieldsUnderElement() throws Exception {
		BlueskyPostElement post = new BlueskyPostElement();
		post.setUrl("https://bsky.app/profile/alice.example.com/post/3kaaaaaaaaa2");
		post.setLoginRequired(true);

		JsonNode json = storeAndLoad(post);

		assertTrue(json.path("element").path("loginRequired").asBoolean());
		assertEquals(post.getUrl(), json.path("url").asText());
	}

	@Test
	public void storedItemExposesRepostAndReply() throws Exception {
		BlueskyPostElement post = new BlueskyPostElement();
		post.setUrl("https://bsky.app/profile/dave.example.com/post/3kddddddddd1");
		post.setOriginalAuthor(user("@dave.example.com", "https://bsky.app/profile/dave.example.com"));
		post.setReply(true);
		post.setReplyToUser(user("@alice.example.com", "https://bsky.app/profile/alice.example.com"));
		post.setReplyToUrl("https://bsky.app/profile/alice.example.com/post/3kaaaaaaaaa2");

		JsonNode element = storeAndLoad(post).path("element");

		assertEquals("@dave.example.com", element.path("originalAuthor").path("username").asText());
		assertTrue(element.path("reply").asBoolean());
		assertEquals("@alice.example.com", element.path("replyToUser").path("username").asText());
		assertEquals(post.getReplyToUrl(), element.path("replyToUrl").asText());
	}

	/**
	 * As stored, then loaded back from the database and written by the API.
	 */
	private JsonNode storeAndLoad(BlueskyPostElement post) throws Exception {
		ExternalFeedTimelineElement stored = new ExternalFeedTimelineElement(post);
		stored.serializeElement();
		ExternalFeedTimelineElement loaded = new ExternalFeedTimelineElement();
		loaded.setElementJson(stored.getElementJson());
		loaded.setElementClassName(stored.getElementClassName());
		loaded.deserializeElement();
		return mapper.readTree(mapper.writeValueAsString(loaded));
	}

	private static BlueskyUser user(String username, String url) {
		BlueskyUser user = new BlueskyUser();
		user.setUsername(username);
		user.setUrl(url);
		return user;
	}

}
