package net.mixednutz.app.server.entity.post.journal;

import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import org.hibernate.annotations.NotFound;
import org.hibernate.annotations.NotFoundAction;

import com.fasterxml.jackson.annotation.JsonIgnore;

import net.mixednutz.app.server.entity.User;
import net.mixednutz.app.server.entity.post.AbstractTag;

@Entity
@DiscriminatorValue(JournalTag.TYPE)
public class JournalTag extends AbstractTag {

	public static final String TYPE = "Journal";
	
	private Journal journal;
	
	public JournalTag(Journal journal, String tag) {
		super(TYPE, tag);
		this.journal = journal;
	}
	
	public JournalTag(Journal journal, String tag, User user) {
		super(TYPE, tag, user.getUserId());
		this.journal = journal;
	}

	public JournalTag() {
		super(TYPE);
	}

	@JsonIgnore
	@ManyToOne()
	@JoinColumn(name="journal_id")
	@NotFound(action=NotFoundAction.IGNORE)
	public Journal getJournal() {
		return journal;
	}

	public void setJournal(Journal journal) {
		this.journal = journal;
	}
	
}
