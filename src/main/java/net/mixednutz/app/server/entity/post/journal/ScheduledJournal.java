package net.mixednutz.app.server.entity.post.journal;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.OneToOne;

import net.mixednutz.app.server.entity.post.AbstractScheduledPost;
import net.mixednutz.app.server.entity.post.Post;

@Entity
@DiscriminatorValue(ScheduledJournal.SCHEDULED_POST_TYPE)
public class ScheduledJournal extends AbstractScheduledPost {
	
	public static final String SCHEDULED_POST_TYPE = "Journal";

	private Journal journal;
	
	public ScheduledJournal() {
		super(SCHEDULED_POST_TYPE);
	}

	@OneToOne(mappedBy="scheduled", targetEntity=Journal.class)
	public Journal getJournal() {
		return journal;
	}

	public void setJournal(Journal journal) {
		this.journal = journal;
	}
	
	@Override
	public Post<?> post() {
		return journal;
	}

	@Override
	public Post<?> inReplyTo() {
		return null;
	}

}
