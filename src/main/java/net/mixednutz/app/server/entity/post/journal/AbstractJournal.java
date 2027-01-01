package net.mixednutz.app.server.entity.post.journal;

import jakarta.persistence.Column;
import jakarta.persistence.Lob;
import jakarta.persistence.MappedSuperclass;
import jakarta.persistence.Transient;

import org.hibernate.Length;

import net.mixednutz.app.server.entity.post.AbstractPost;
import net.mixednutz.app.server.entity.post.AbstractPostComment;


/**
 * @author Andy
 */
@MappedSuperclass
public abstract class AbstractJournal<C extends AbstractPostComment> extends AbstractPost<C>   {
	
	private String subject;
	private String subjectKey; //For URL lookups
	private String body; 
		
	
	@Transient
	@Override
	public String getUri() {
		return null;
	}
	@Column(name="subject")
	public String getSubject() {
		return this.subject;
	}
	@Column(name="subject_key")
	public String getSubjectKey() {
		return subjectKey;
	}
	@Lob
	@Column(name="body", length=Length.LONG32)
//	@Column(name="body", columnDefinition="LONGTEXT")
	public String getBody() {
		return body;
	}		
	public void setBody(String body) {
		this.body = body;
	}
	public void setSubject(String subject) {
		this.subject = subject;
	}
	public void setSubjectKey(String subjectKey) {
		this.subjectKey = subjectKey;
	}	
}
