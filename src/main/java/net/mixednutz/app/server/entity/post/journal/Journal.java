package net.mixednutz.app.server.entity.post.journal;

import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Set;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;

import net.mixednutz.app.server.entity.CommentsAware;
import net.mixednutz.app.server.entity.CrosspostsAware;
import net.mixednutz.app.server.entity.ExternalFeedContent;
import net.mixednutz.app.server.entity.ReactionsAware;
import net.mixednutz.app.server.entity.TagsAware;

@Entity
@Table(name="Journal")
public class Journal extends AbstractJournal<JournalComment> implements 
	CommentsAware<JournalComment>, TagsAware<JournalTag>, ReactionsAware<JournalReaction>,
	CrosspostsAware {
	
	private ScheduledJournal scheduled;
	private List<ScheduledJournalUpdate> scheduledUpdates;
	
	private LocalDate publishDateKey; //For URL lookups
	private List<JournalComment> comments;
	private Set<JournalTag> tags;
	private Set<JournalReaction> reactions;
	private Set<ExternalFeedContent> crossposts;
	private Set<JournalView> views;
	private String filteredBody;
	
	@OneToOne(cascade = CascadeType.ALL)
    @JoinColumn(name="scheduled_id")
	public ScheduledJournal getScheduled() {
		return scheduled;
	}

	public void setScheduled(ScheduledJournal scheduled) {
		this.scheduled = scheduled;
	}

	@Fetch(FetchMode.SELECT)
	@OneToMany(mappedBy="journal", cascade=CascadeType.ALL, orphanRemoval=true)
	public List<ScheduledJournalUpdate> getScheduledUpdates() {
		return scheduledUpdates;
	}

	public void setScheduledUpdates(List<ScheduledJournalUpdate> scheduledUpdates) {
		this.scheduledUpdates = scheduledUpdates;
	}

	@Override
	public void onPersist() {
		super.onPersist();
		if (scheduled!=null) {
			publishDateKey = scheduled.getPublishDate().toLocalDate();
		} else {
			//TODO Grab the current user's timezone and do LocalDate.now(zoneId)
			publishDateKey = LocalDate.now();
		}
	}

	public LocalDate getPublishDateKey() {
		return publishDateKey;
	}

	@Override
	public void setDatePublished(ZonedDateTime datePublished) {
		super.setDatePublished(datePublished);
		if (datePublished!=null) {
			publishDateKey = datePublished.toLocalDate();
		}	
	}

	@OneToMany(mappedBy="journal", fetch=FetchType.EAGER, cascade={CascadeType.REMOVE})
	@OrderBy("dateCreated asc")
	public List<JournalComment> getComments() {
		return comments;
	}
	
	@Fetch(FetchMode.SELECT)
	@OneToMany(mappedBy="journal", cascade=CascadeType.ALL, orphanRemoval=true)
	public Set<JournalTag> getTags() {
		return tags;
	}
	
	@Fetch(FetchMode.SELECT)
	@OneToMany(mappedBy="journal", cascade=CascadeType.ALL, orphanRemoval=true)
	public Set<JournalReaction> getReactions() {
		return reactions;
	}
	
	@JoinTable(name="Journal_Crossposts")
	@ManyToMany(cascade=CascadeType.ALL)
	public Set<ExternalFeedContent> getCrossposts() {
		return crossposts;
	}

	@OneToMany(mappedBy="journal", orphanRemoval=true)
	public Set<JournalView> getViews() {
		return views;
	}

	@Transient
	public String getFilteredBody() {
		return filteredBody;
	}

	public void setComments(List<JournalComment> comments) {
		this.comments = comments;
	}

	public void setPublishDateKey(LocalDate publishDateKey) {
		this.publishDateKey = publishDateKey;
	}
	
	public void setTags(Set<JournalTag> tags) {
		this.tags = tags;
	}

	public void setReactions(Set<JournalReaction> reactions) {
		this.reactions = reactions;
	}
	
	public void setCrossposts(Set<ExternalFeedContent> crossposts) {
		this.crossposts = crossposts;
	}

	public void setViews(Set<JournalView> views) {
		this.views = views;
	}
	
	public void setFilteredBody(String filteredBody) {
		this.filteredBody = filteredBody;
	}

	@Transient
	public String getUri() {
		if (getSubjectKey()!=null && getOwner()!=null && getOwner().getUsername()!=null) {
			return "/"+getOwner().getUsername().replaceAll(" ", "")+
					"/journal/"+
					publishDateKey.get(ChronoField.YEAR)+"/"+
					publishDateKey.get(ChronoField.MONTH_OF_YEAR)+"/"+
					publishDateKey.get(ChronoField.DAY_OF_MONTH)+"/"+
					getSubjectKey();
		}
		return "/journal/id/"+getId();
	}
	
}
