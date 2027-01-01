package net.mixednutz.app.server.entity.post.journal;

import jakarta.persistence.ConstraintMode;
import jakarta.persistence.DiscriminatorValue;
import jakarta.persistence.Entity;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Transient;

import com.fasterxml.jackson.annotation.JsonIgnore;

import net.mixednutz.app.server.entity.post.AbstractPostComment;
import net.mixednutz.app.server.entity.post.Post;
import net.mixednutz.app.server.entity.post.PostComment;

@Entity
@DiscriminatorValue(JournalComment.JOURNAL_COMMENT_TYPE)
public class JournalComment extends AbstractPostComment {
	
	public static final String JOURNAL_COMMENT_TYPE = "Journal";
	
	private Journal journal;
	
	public JournalComment() {
		super(JOURNAL_COMMENT_TYPE);
	}

	@JsonIgnore
	@ManyToOne()
	@JoinColumn(name="journal_id",
		foreignKey=@ForeignKey(ConstraintMode.NO_CONSTRAINT))
	public Journal getJournal() {
		return journal;
	}
	
	public void setJournal(Journal journal) {
		this.journal = journal;
	}

	@Transient
	public String getUri() {
		return journal.getUri()+"#"+getCommentId();
	}

	@Transient
	public String getUriNoAnchor() {
		return journal.getUri()+"/comment/"+getCommentId();
	}

	@Override
	public <P extends Post<C>, C extends PostComment> void setPost(P post) {
		this.journal = (Journal) post;
	}
	
	@SuppressWarnings("unchecked")
	@Override
	@Transient
	public <P extends Post<C>, C extends PostComment> P getPost() {
		return (P) journal;
	}
}