package net.mixednutz.app.server.manager.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.mixednutz.api.core.model.Notification;
import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.post.AbstractCommentNotification;
import net.mixednutz.app.server.entity.post.Post;
import net.mixednutz.app.server.entity.post.journal.Journal;
import net.mixednutz.app.server.manager.ApiManager;
import net.mixednutz.app.server.repository.UserRepository;

public class NotificationTimelineManagerImplTest {
	
	private NotificationTimelineManagerImpl manager;
	
	@BeforeEach
	public void setup() {
		User author = new User();
		author.setUserId(1L);
		author.setUsername("<i>reader</i>");
		
		manager = new NotificationTimelineManagerImpl();
		manager.apiManager = mock(ApiManager.class);
		manager.userRepository = mock(UserRepository.class);
		when(manager.userRepository.findById(1L)).thenReturn(Optional.of(author));
	}
	
	@Test
	public void namesAndTitlesAreNotHtml() {
		AbstractCommentNotification<?, ?> notification = mock(AbstractCommentNotification.class);
		when(notification.getAuthorId()).thenReturn(1L);
		when(notification.getPostTypeDisplayName()).thenReturn("journal");
		when(notification.getPostSubject()).thenReturn("Tom & <img src=x onerror=alert(1)>");
		
		Notification result = manager.getCommentNotificationItem(
				Map.<Post<?>, List<AbstractCommentNotification<?, ?>>>entry(new Journal(), List.of(notification)));
		
		assertEquals("<span class=\"author\">&lt;i&gt;reader&lt;/i&gt;</span> replied to your journal "
				+ "<span class=\"title\">Tom &amp; &lt;img src=x onerror=alert(1)&gt;</span> ", result.getHtmlMessage());
	}

}
