package net.mixednutz.app.server.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import net.mixednutz.api.bluesky.model.BlueskyPostElement;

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

		// As stored, then loaded back from the database
		ExternalFeedTimelineElement stored = new ExternalFeedTimelineElement(post);
		stored.serializeElement();
		ExternalFeedTimelineElement loaded = new ExternalFeedTimelineElement();
		loaded.setElementJson(stored.getElementJson());
		loaded.setElementClassName(stored.getElementClassName());
		loaded.deserializeElement();

		JsonNode json = mapper.readTree(mapper.writeValueAsString(loaded));

		assertTrue(json.path("element").path("loginRequired").asBoolean());
		assertEquals(post.getUrl(), json.path("url").asText());
	}

}
