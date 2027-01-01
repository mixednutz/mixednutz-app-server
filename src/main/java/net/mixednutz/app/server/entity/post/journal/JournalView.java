package net.mixednutz.app.server.entity.post.journal;

import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;

import net.mixednutz.app.server.entity.post.AbstractPostView;

@Entity
public class JournalView extends AbstractPostView {
	
	private Journal journal;

	@ManyToOne
	@JoinColumn(name=ViewPK.POST_ID_COLUMN_NAME, insertable=false, updatable=false)
	public Journal getJournal() {
		return journal;
	}

	public void setJournal(Journal journal) {
		this.journal = journal;
	}
	
}
