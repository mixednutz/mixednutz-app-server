var keepAliveTimer = null;
var lastKeepAlive = 0;

/*
 * Keeps the session alive while the user is active on the page, and keeps the
 * page's CSRF token current.
 *
 * If the page sits idle past the session timeout (a sleeping laptop, a
 * background tab), the server session and its CSRF token expire. The next
 * request logs the user back in through the remember-me cookie, with a new
 * session and token, so the forms on the page would be rejected. The
 * keepAlive response carries the current token, and it's copied into the page.
 */
$(document).ready(function(){
  console.log('ready keepAlive listener');

  showSessionExpiredMessage();

  var ping = function(){
    lastKeepAlive = Date.now();
    $.ajax({
      url: '/internal/keepAlive',
      type: "GET",
      xhrFields: {withCredentials: true},
      success: function(data, status, xhr){
        updateCsrfToken(xhr.getResponseHeader('X-CSRF-TOKEN'), xhr.getResponseHeader('X-CSRF-PARAM'));
      }
    });
  };

  var keepAliveFunction = function(){
    if (keepAliveTimer != null) {
      clearTimeout(keepAliveTimer);
    }
    keepAliveTimer = setTimeout(ping, 3000);
  };

  // When the user comes back to the page, refresh right away (at most every 15s)
  var pingIfStale = function(){
    if (Date.now() - lastKeepAlive > 15000) {
      ping();
    }
  };

  $('body').bind('click keypress scroll', keepAliveFunction);
  $('textarea input').bind('click keypress', keepAliveFunction);
  document.addEventListener('visibilitychange', function(){
    if (document.visibilityState === 'visible') {
      pingIfStale();
    }
  });
  $(window).on('focus', pingIfStale);

});

/*
 * Puts a new CSRF token everywhere the page holds one: the meta tag (read by
 * AJAX calls), the global used by the common AJAX setup when the page has it,
 * and the hidden field of every form.
 */
function updateCsrfToken(token, paramName) {
  if (!token) {
    return;
  }
  paramName = paramName || '_csrf';
  $("meta[name='_csrf']").attr('content', token);
  if (typeof csrfToken !== 'undefined') {
    csrfToken = token;
  }
  $("form input[type='hidden']").filter(function(){
    return this.name === paramName;
  }).val(token);
}

/*
 * After a form was rejected because the session had expired, the server sends
 * the user back here with ?sessionExpired=1. Tell them, and tidy the URL.
 */
function showSessionExpiredMessage() {
  if (!window.URLSearchParams) {
    return;
  }
  var params = new URLSearchParams(window.location.search);
  if (!params.has('sessionExpired')) {
    return;
  }
  var alert = $('<div class="alert alert-warning alert-dismissible" role="alert"'
      + ' style="position:fixed;top:10px;left:50%;transform:translateX(-50%);z-index:2000;max-width:90%;">'
      + '<button type="button" class="close" data-dismiss="alert" aria-label="Close"><span aria-hidden="true">&times;</span></button>'
      + 'Your session had expired, so that wasn\'t saved. Please try again.'
      + '</div>');
  $('body').append(alert);

  params.delete('sessionExpired');
  if (window.history && window.history.replaceState) {
    var query = params.toString();
    window.history.replaceState(null, '', window.location.pathname + (query ? '?' + query : '') + window.location.hash);
  }
}
