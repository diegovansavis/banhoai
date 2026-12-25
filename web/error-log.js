// AgendaFio — envia erros do cliente para os logs do painel admin (sem senhas/dados sensíveis).
(function () {
  var sent = 0;
  var seen = {};
  function send(message, context) {
    message = String(message || '').slice(0, 500);
    if (!message || seen[message]) return; // mesmo erro uma vez só por abertura
    seen[message] = 1;
    if (sent >= 10) return; sent++;
    try {
      var inApp = /AgendaFio(Android|App)/i.test(navigator.userAgent || '');
      fetch('/api/logs/client', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, keepalive: true,
        body: JSON.stringify({
          source: inApp ? 'apk' : 'site',
          where: location.pathname,
          message: message,
          context: String(context || '').slice(0, 500)
        })
      }).catch(function () {});
    } catch (e) {}
  }
  window.addEventListener('error', function (e) {
    send('Erro na tela: ' + (e.message || 'erro sem detalhe em ' + location.pathname), (e.filename || '') + ':' + (e.lineno || ''));
  });
  window.addEventListener('unhandledrejection', function (e) {
    var r = e && e.reason;
    var msg = (r && r.message) || (typeof r === 'string' ? r : '') || 'promessa rejeitada sem detalhe em ' + location.pathname;
    send('Erro não tratado: ' + msg, (r && r.stack ? String(r.stack).split('\n')[1] || '' : ''));
  });
  var _fetch = window.fetch;
  window.fetch = function (input, opts) {
    var url = typeof input === 'string' ? input : (input && input.url) || '';
    // A conexão de espera (wait-appointments) cai e reconecta sozinha de
    // propósito — queda dela é funcionamento normal, não erro pra logar.
    var isWait = url.indexOf('/api/barber/wait-appointments') !== -1;
    return _fetch.apply(this, arguments).then(function (res) {
      try {
        if (!isWait && !res.ok && url.indexOf('/api/') !== -1 && url.indexOf('/api/logs/client') === -1 && res.status >= 400 && res.status !== 401) {
          var path = url.split('?')[0];
          res.clone().json().then(function (d) {
            send('Falha ' + res.status + ' em ' + path, (d && (d.error || d.message)) || '');
          }).catch(function () { send('Falha ' + res.status + ' em ' + path, ''); });
        }
      } catch (e) {}
      return res;
    }, function (err) {
      if (!isWait && url.indexOf('/api/') !== -1 && url.indexOf('/api/logs/client') === -1)
        send('Sem conexão em ' + url.split('?')[0], (err && err.message) || '');
      throw err;
    });
  };
})();
