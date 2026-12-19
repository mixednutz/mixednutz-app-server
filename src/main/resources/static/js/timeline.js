var unreadContent=null;
var refreshId;
var snackbar;
var defaultTitleBar = document.title;
	

function startTimeout(readCallback, nextPage) {
	if (refreshId!=null) {
		console.log('[startTimeout] clearing Timeout '+refreshId);
  		clearTimeout(refreshId);	
	}
	refreshId = setTimeout(function(){
		console.log('[Timeout:'+refreshId+'] Timeout '+JSON.stringify(nextPage));
		refreshId = null;
		readCallback(nextPage);
	}, 30*1000);
	console.log('[startTimeout] Timeout '+refreshId+' set for 30 seconds');
}

/*
 * The request that checks for items newer than the first page. An empty first
 * page has no reversePage (there's no item to start from), so ask for the
 * first page again: anything it finds is new.
 */
function sincePageOf(page) {
	if (page.reversePage!=null) {
		return page.reversePage;
	}
	var pageSize = page.pageRequest!=null ? page.pageRequest.pageSize : null;
	return {start: null, pageSize: pageSize, direction: 'GREATER_THAN'};
}

function readTimeline(url, data, elementsSelector, renderCallback, readMoreCallback, readSinceCallback) {
	
	removePager();
	$(elementsSelector).empty();
 
  	buildLoading().appendTo(".timeline");
	
  	console.log(url);  
  	
	$.ajax({
		type: 'GET', 
		url: url, 
//		data: JSON.stringify(data),
		contentType: 'application/json; charset=utf-8',
		dataType: 'json',
		success: function(page){
			
			//Render
			renderCallback(page, 'append');
			$(elementsSelector+' .prerender').removeClass('prerender');
			  				
			$('.timeline .loading').remove();
			
			if (readMoreCallback!=null) {
				//Pager
				buildPager(page, function(timeline){
					readMoreCallback(timeline.nextPage);
				}).appendTo(".timeline");
			}
			
			if (readSinceCallback!=null) {
				//Timeout
				startTimeout(readSinceCallback, sincePageOf(page));
			}
		},
		timeout: 120*1000,
		error: function(jqXHR, textStatus, errorThrown) {
			if (textStatus==='timeout') {
				readTimeline(url, data, elementsSelector, renderCallback, readMoreCallback, readSinceCallback)
			} else {
				console.log('[readTimeline/error]: '+textStatus+' '+errorThrown);
				console.log(jqXHR);
			}
		}
	});
}

function readTimelineSince(url, data, elementsSelector, renderCallback, readSinceCallback) {
	var startTime = new Date();  		
	$.ajax({
		type: 'POST', 
		url: url, 
		data: JSON.stringify(data),
		contentType: 'application/json; charset=utf-8',
		dataType: 'json',
		success: function(page){
			var endTime = new Date();
			var timeDiff = (endTime-startTime)/1000;
			console.log('[readTimelineSince] Latency: '+timeDiff+' secs');
			if (page.items.length>0) {
				if (unreadContent==null || page.items.length>unreadContent.items.length) {
					console.log("Found feed items by looking for "+JSON.stringify(data));
					
					//Snackbar
					onNewItemsNotification(page, elementsSelector, renderCallback, readSinceCallback);
  				}
			}
			unreadContent = page;
			
			//Prerender content
			renderCallback(unreadContent, 'prepend');
			
			if (page.items.length<=200) {
  				//Repeat readSinceCallback with currentPage.
  				//The readSinceCallback with nextPage happens on snackbar close.
				startTimeout(readSinceCallback, page.pageRequest);	
			} else {
				console.log("There's more than 200 unread items! Is there anyone there?  I'm going to sleep now.");
			}
		},
		timeout: 120*1000,
		error: function(jqXHR, textStatus, errorThrown) {
			if (textStatus==='timeout') {
				//Try again
				readTimelineSince(url, data, renderCallback, readSinceCallback)
			} else {
				console.log('[readTimelineSince/error]: '+textStatus+' '+errorThrown);
				console.log(jqXHR);
			}
		}
	});
}

function readTimelineMore(url, data, elementsSelector, renderCallback, readMoreCallback) {

	removePager();
	
	buildLoading().appendTo(".timeline");
	
	$.ajax({
		type: 'POST', 
		url: url, 
		data: JSON.stringify(data),
		contentType: 'application/json; charset=utf-8',
		dataType: 'json',
		success: function(page){
			//Render
			renderCallback(page, 'append');
			$(elementsSelector+' .prerender').removeClass('prerender');
			
			$('.timeline .loading').remove();
			
			//Pager
			buildPager(page, function(timeline){
				readMoreCallback(timeline.nextPage);
			}).appendTo(".timeline");
							
		},
		timeout: 120*1000,
		error: function(jqXHR, textStatus, errorThrown) {
			console.log(jqXHR);
			console.log('[readTimelineMore/error]: '+textStatus+' '+errorThrown);
		}
	});
}

function onNewItemsNotification(page, elementsSelector, renderCallback, readSinceCallback) {
	if (snackbar!=null) {
		snackbar.remove();
	}
	document.title = '('+page.items.length+') '+defaultTitleBar;
	snackbar = $.snackbar({
 		content: '&#8593; You have '+page.items.length+' new items',
 		timeout: 0, 
 		style: "notificationbar",
 		onClose: function() {
 			document.title = defaultTitleBar;
 			
 			//Timeout
 			//Initiating this direction was prevPage, but continuing it is nextPage
 			console.log("next page is "+JSON.stringify(page.nextPage)+". is this right?")
 			startTimeout(readSinceCallback, page.nextPage);
							
 			//Render
 			var numOfPrerenders = $(elementsSelector+' .prerender').length;
 			var scrollToElement = $(elementsSelector+' .prerender').eq(numOfPrerenders-1);
 			$(elementsSelector+' .prerender').removeClass('prerender');
 			console.log(scrollToElement);
			$('html, body').animate({
				//51 is the size of the menu bar 60 is the height of input box
		        scrollTop: scrollToElement.offset().top - 51 - 60
		    	}, 500); 	
 			
 			unreadContent = null;
 		}});
}

function buildLoading() {
	return $('<div class="loading"><i class="fa fa-spinner fa-pulse fa-3x fa-fw"></i><span class="sr-only">Loading...</span></div>');
}
function buildPager(timeline, loadTimelineFunction) {
	var pager = $('<nav id="timeline_pager"><ul class="pager"></ul></nav>');
	if (timeline.hasNext) {
		$('<li class="pager-prev"><a>Load More</a></li>').appendTo(pager.find('ul'))
	}
	pager.find('.pager-prev a').click(function(e){
		pager.remove();
		loadTimelineFunction(timeline);
	});
	return pager;
}
function removePager() {
	$('#timeline_pager').remove();
}

function formatDateTodayYesterday(date, callback) {
	var now = new Date();
	if (now.toDateString()==date.toDateString()) {
		return "<span class=\"today\">Today</span>";
	}
	var yesterday = new Date(now-1);
	if (yesterday.toDateString()==date.toDateString()) {
		return "Yesterday";
	}
	if (callback!=null) {
		return callback(date);
	}
	return date.toLocaleDateString();
}

function formatDateTimeTodayYesterday(date, dateCallback, timeCallback) {
	var time = date.toLocaleTimeString();
	if (timeCallback!=null) {
		time = timeCallback(date);
	}
	return formatDateTodayYesterday(date, dateCallback) + " at " + time;
}

/*
 * External embeds (oEmbed, avatars) come from other sites, which a firewall
 * may block. Hosts that fail are remembered for the session and skipped, so a
 * feed doesn't queue requests that will only hang. A host counts as
 * unreachable after UNREACHABLE_AFTER failures; an oEmbed call that gets no
 * answer at all counts as all of them.
 */
var EMBED_HOST_FAILURES_KEY = 'embedHostFailures';
var EMBED_TIMEOUT_MS = 5000;
var UNREACHABLE_AFTER = 3;

function embedHostOf(url) {
	try {
		return new URL(url, window.location.href).host;
	} catch (e) {
		return null;
	}
}
function getEmbedHostFailures() {
	try {
		return JSON.parse(sessionStorage.getItem(EMBED_HOST_FAILURES_KEY)) || {};
	} catch (e) {
		return {};
	}
}
function isEmbedHostUnreachable(url) {
	var host = embedHostOf(url);
	return host!=null && (getEmbedHostFailures()[host] || 0) >= UNREACHABLE_AFTER;
}
function noteEmbedHostFailure(url, count) {
	var host = embedHostOf(url);
	if (host==null || host==window.location.host) {
		return;
	}
	var failures = getEmbedHostFailures();
	failures[host] = (failures[host] || 0) + count;
	if (failures[host] >= UNREACHABLE_AFTER) {
		console.log('[embed] '+host+' is unreachable; skipping it for this session');
	}
	try {
		sessionStorage.setItem(EMBED_HOST_FAILURES_KEY, JSON.stringify(failures));
	} catch (e) {
		// storage full or disabled: just don't remember
	}
}

function setExternalAvatar(img, avatar) {
	var fallback = getRelativePath('/img/nophoto.gif');
	img.attr('loading', 'lazy');
	if (avatar==null || avatar.src==null || isEmbedHostUnreachable(avatar.src)) {
		img.attr('src', fallback);
		return;
	}
	img.attr('title', avatar.title);
	img.one('error', function() {
		noteEmbedHostFailure(avatar.src, 1);
		img.attr('src', fallback);
	});
	// After the caller has added the element to the page, so loading="lazy"
	// applies and only avatars that scroll into view are fetched
	setTimeout(function() {
		img.attr('src', avatar.src);
	}, 0);
}

/*
 * Replaces the "Show Preview" button with a note saying why there's no preview.
 */
function showPreviewUnavailable(preview, oembedDiv, message) {
	oembedDiv.remove();
	preview.find('.oembedToggle').empty().append(
			$('<small class="text-muted"></small>').text(message));
}

/*
 * The network's name from the element type's id ("bluesky_post" -> "Bluesky").
 */
function networkNameOf(element) {
	var id = element.type!=null && element.type.id!=null ? element.type.id.split('_')[0] : null;
	if (!id) {
		return 'the original site';
	}
	return id.charAt(0).toUpperCase()+id.slice(1);
}

/*
 * For a post whose author hides their posts from logged-out viewers: the site
 * won't embed it, so link to it instead of offering a preview.
 */
function showLoginRequired(preview, oembedDiv, element) {
	oembedDiv.remove();
	var note = $('<small class="text-muted"></small>')
		.text('User hides their posts from unauthenticated users. ');
	if (element.url!=null) {
		$('<a target="_blank" rel="noopener"></a>')
			.attr('href', element.url)
			.text('See this post on '+networkNameOf(element))
			.appendTo(note);
		note.append('.');
	}
	preview.find('.oembedToggle').empty().append(note);
}

/*
 * A user's name, linked to href (their profile on the external site if none
 * is given) and opening in a new tab.
 */
function externalUserLink(user, href) {
	return $('<a target="_blank" rel="noopener"></a>')
		.attr('href', href!=null ? href : user.url)
		.text(user.displayName!=null && user.displayName.trim()!="" ? user.displayName : user.username);
}

/*
 * Lines above an external item saying it's a repost or a reply, which the
 * item otherwise only shows in its embed. Null if it's neither.
 */
function buildExternalContext(element, providerElement) {
	var context = $('<div class="externalContext"></div>');
	if (providerElement.originalAuthor!=null) {
		// postedByUser is who reposted it
		$('<small class="text-muted"></small>')
			.append('<i class="fas fa-retweet"></i> Reposted by ')
			.append(externalUserLink(element.postedByUser))
			.appendTo($('<div></div>').appendTo(context));
	}
	if (providerElement.reply) {
		var line = $('<small class="text-muted"></small>')
			.append('<i class="fas fa-reply"></i> ');
		if (providerElement.replyToUser!=null) {
			// Links to the post replied to
			line.append('Replying to ')
				.append(externalUserLink(providerElement.replyToUser, providerElement.replyToUrl));
		} else {
			// The post replied to was deleted, is from a blocked account, or
			// wasn't included in the feed
			line.append('Replying to another post');
		}
		line.appendTo($('<div></div>').appendTo(context));
	}
	return context.children().length>0 ? context : null;
}

// Embed scripts already added to this page, by src
var loadedEmbedScripts = {};

/*
 * Inserts a rich oEmbed's HTML, running each of its scripts only once per
 * page. Bluesky's HTML ends with <script src=".../embed.js">, which declares
 * top-level consts: run a second time it fails ("redeclaration of const"), and
 * every later preview would stay as plain quoted text. When it first runs it
 * turns every embed on the page into the real thing; after that, it's asked to
 * scan each new one.
 */
function showOembedHtml(oembedDiv, html) {
	// keepScripts=true: parsed, not run
	var nodes = $.parseHTML(html, document, true) || [];
	var scripts = [];
	var content = [];
	$.each(nodes, function(i, node) {
		(node.nodeName==='SCRIPT' ? scripts : content).push(node);
	});
	oembedDiv.empty().append(content);
	$.each(scripts, function(i, script) {
		var src = script.getAttribute('src');
		if (!src) {
			// Inline scripts aren't run
			return;
		}
		if (loadedEmbedScripts[src]) {
			// Already added. If it hasn't run yet, it scans the whole page,
			// this embed included, when it does
			if (window.bluesky!=null && typeof window.bluesky.scan==='function') {
				window.bluesky.scan(oembedDiv[0]);
			}
			return;
		}
		loadedEmbedScripts[src] = true;
		var tag = document.createElement('script');
		tag.src = src;
		tag.async = true;
		tag.charset = 'utf-8';
		document.head.appendChild(tag);
	});
}

function loadOembed(oembedHref, preview, paneBody, oembedDiv) {
	$.ajax({
		type: 'GET',
		url: oembedHref+"&align=center",
		// Plain JSON over CORS. Bluesky's oEmbed endpoint has no JSONP support
		// (Twitter's did, but that module is retired)
		dataType: "json",
		timeout: EMBED_TIMEOUT_MS,
		success: function(data){
			if (data.type=="rich") {
				showOembedHtml(oembedDiv, data.html);
			} else if (data.type=="photo") {
				oembedDiv.remove();
				paneBody.find(".image img").attr('src', data.url);
			}
		},
		error: function(jqXHR) {
			console.log('[oembed] error:'+oembedHref);
			// Keep the title and description; replace only the embed
			if (jqXHR.status==0) {
				// No answer (timeout, blocked or offline), not an error from the host
				noteEmbedHostFailure(oembedHref, UNREACHABLE_AFTER);
				showPreviewUnavailable(preview, oembedDiv, 'Preview could not be loaded');
			} else {
				// The host refused, e.g. Bluesky's 403 for authors who hide
				// their posts from logged-out viewers
				showPreviewUnavailable(preview, oembedDiv, 'Public preview not available');
			}
		}
	});
}

function buildExternalFeedTimelineElement(element, feedId) {
	var type = element.type.id;
	var id = type+"_"+element.providerId;
	// getElementById, not $("#"+id): ids like Bluesky's at://did:plc:.../app.bsky.feed.post/...
	// are not valid CSS selectors and make jQuery throw
	if (document.getElementById(id)!=null) {
		console.log(id+" already exists");
		return null;
	}
	var template = $('#template_oembed').clone();
	template.attr("id",id); 	
	
	var oembedHref = null;
	if (element.alternateLinks!=null) {
		for (altLinkIdx in element.alternateLinks) {
			if (element.alternateLinks[altLinkIdx].type=="application/json+oembed") {
				oembedHref = element.alternateLinks[altLinkIdx].href;
			}
		}	
	}
	// Stored items come wrapped, with the provider's own element (and its
	// extra fields, like Bluesky's loginRequired) under "element"
	var providerElement = element.element!=null ? element.element : element;
	// For a repost, show the original post's author; the context line names
	// who reposted it
	var author = providerElement.originalAuthor!=null ? providerElement.originalAuthor : element.postedByUser;
	var context = buildExternalContext(element, providerElement);
	if (context!=null) {
		template.find(".oembedElement").prepend(context);
	}
	//Default stuff (avatar/username/date)
	setExternalAvatar(template.find(".avatar img"), author.avatar);
	template.find(".avatar a").attr({
		'href':author.url,
		'target':'_new'});
	template.find(".username .name").text(author.displayName);
	template.find(".username a")
		.attr('href',author.url)
		.attr('target','_new');
	template.find(".username .screenname").text(author.username);
	template.find(".createdAt span").text(new Date(element.postedOnDate).toLocaleString());
	//Preview
	var preview = template.find(".preview");
	//preview.css('display','none');
	var paneBody = preview.find(".pane-body");
	var oembedDiv = preview.find(".oembed");
	paneBody.find(".title").html(element.title);
 	paneBody.find(".description").html(element.description);
 	preview.find("a.pane").attr({
			"href":element.url});
	if (providerElement.loginRequired) {
		showLoginRequired(preview, oembedDiv, element);
	} else if (oembedHref!=null && !isEmbedHostUnreachable(oembedHref)) {
		// Fetched on the first "Show Preview", not while the feed renders: the
		// embed's HTML loads the site's script and an iframe for every post
		var oembedRequested = false;
		preview.find('.oembedToggle button').on('click', function(){
			if (!oembedRequested && isEmbedHostUnreachable(oembedHref)) {
				// Found unreachable after this item was rendered
				showPreviewUnavailable(preview, oembedDiv, 'Preview could not be loaded');
				return;
			}
			if (!oembedRequested) {
				oembedRequested = true;
				loadOembed(oembedHref, preview, paneBody, oembedDiv);
			}
			if (oembedDiv.attr('hidden')) {
				oembedDiv.removeAttr('hidden');
			} else {
				oembedDiv.attr('hidden', true);
			}

  		});
	} else {
		oembedDiv.remove();
		preview.find('.oembedToggle').remove();
	}
	
	return template;
}

function buildInternalTimelineElement(element) {
	var type = element.type.id;
	var id = type+"_"+element.providerId;
	if ($("#"+id).length>0) {
		console.log(id+" already exists");
		return null;
	}
	
	var template = $('#template_'+element.type.name).clone();
	console.log('looking for '+'#template_'+element.type.name);
	console.log(element);
	template.attr("id",id); 	
	
	//Default stuff (avatar/username/date)
	template.find(".avatar img").attr({
		'src':element.postedByUser.avatar.src,
		'title':element.postedByUser.avatar.title});
	template.find(".avatar a").attr({
		'href':element.postedByUser.url});
	template.find(".username .name").text(
			element.postedByUser.displayName!=null && element.postedByUser.displayName.trim()!=""?element.postedByUser.displayName:element.postedByUser.username);
	template.find(".username a")
		.attr('href',element.postedByUser.url);
	if (element.postedByUser.displayName!=null && element.postedByUser.displayName.trim()!="") {
		template.find(".username .screenname").text(element.postedByUser.username);
	} else {
		var $screenname = template.find(".username .screenname");
    
	    // Target the text node before .screenname and clear its text
	    var prevNode = $screenname[0]?.previousSibling;
	    if (prevNode && prevNode.nodeType === 3) {
	        prevNode.nodeValue = "";
	    }
	    
	    $screenname.remove();
	}
	
	if (element.postedToGroup!=null) {
		
	} else {
		template.find(".owner").remove();
	}
	template.find(".createdAt span").text(new Date(element.postedOnDate).toLocaleString());
	if (element.comments!=null) {
		template.find(".sizeOfComments span").text(element.comments.length);
	}
	template.find(".subject a, .title a")
		.attr('href',element.url)
		.text(element.title);
	console.log(template.find(".inReplyToTitle"));
	console.log(element.inReplyToTitle);
	template.find(".inReplyToTitle")
		.attr('href',element.url)
		.text(element.inReplyToTitle);
	template.find(".preview a.readmore").attr('href',getRelativePath(element.uri));
	//Preview
	var preview = template.find(".preview");
	preview.find(".description").html(element.description);
	//preview.css('display','none');
	var paneBody = preview.find(".pane-body");
	var oembedDiv = preview.find(".oembed").remove();
	paneBody.find(".title").html(element.title);
 	paneBody.find(".description").html(element.description);
 	preview.find("a.pane").attr({
			"href":element.url});
 	//TODO re-implement resharing
 	template.find(".reshared").remove();
 	
    if (element.visibility!=null) {
		populateVisibility(template.find(".visibility-list"), element.visibility)
	}
 	if (element.tags!=null) {
 		populateTags(template.find(".tags-list"), element.tags);
 	}
 	if (element.reactions!=null) {
 		populateReactions(template.find(".reactions-list"), element.reactions);
 	}
 	
 	if (element.additionalData!=null) {
	 	for (i in page.elementCallbacks) {
	 		page.elementCallbacks[i](template, element);
	 	}
 	}
 	
	
	return template;
}

function populateVisibility(appendTo, visibility) {
	console.log("visibility");
	console.log(visibility.visibilityType);
	if (visibility.visibilityType == 'PRIVATE') {
		$("<span class='private'><span class='glyphicon glyphicon-eye-close'></span> Private</span>").appendTo(appendTo);
	} else if (visibility.visibilityType == 'EXTERNAL_GROUP') {
		console.log(visibility.externalGroups);
		for (i in visibility.externalGroups) {
			console.log(visibility.externalGroups[i].providerId);
			$("<span class='externalList'><span class='fab fa-" + visibility.externalGroups[i].providerId +"'></span> <span>"+ visibility.externalGroups[i].name +"</span></span>").appendTo(appendTo);
		}
	} else {
		appendTo.parent().remove();
	}
}

function populateTags(appendTo, tags) {
	if (tags.length==0) {
		appendTo.parent().remove();
	}
	$.each(tags, function(index, tagCount) {
		var comma = index+1<tags.length ? ', ' : '';
		var tag = tagCount.name;
		$("<span class='tag tag_"+tag+"'>"+tag+comma+"</span>").appendTo(appendTo);
	});	
}

function populateReactions(appendTo, reactions) {
	if (reactions.length==0) {
		appendTo.parent().remove();
	}
	$.each(reactions, function(index, reaction) {
		var emojiCode = reaction.unicode;
		var spacer = index+1<reactions.length ? ' ' : '';
		$("<span class='emoji reaction'>"+emojiCode+spacer+"</span>").appendTo(appendTo);
	});	
}


