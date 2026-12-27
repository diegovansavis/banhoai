// BanhoAí — log SÓ de erros pro painel admin (pedido do Diego em 27/12/2026).
// Clique em botão, formulário enviado e servidor OK NÃO entram: uso normal
// não é erro. Só falha de verdade: erro na tela, promessa rejeitada e
// chamada ao servidor que falhou/recusou.
// NUNCA envia senha, CPF, telefone ou valor digitado em campo.
(function () {
  var sent = 0;
  var seen = {};
  function clean(v) {
    return String(v == null ? '' : v)
      .replace(/[\w.+-]+@[\w-]+\.[\w.]+/g, '[email]')
      .replace(/\d{3}\.?\d{3}\.?\d{3}-?\d{2}/g, '[cpf]')
      .replace(/\(?\d{2}\)?\s?9?\d{4}-?\d{4}/g, '[telefone]')
      .replace(/\b\d{8,}\b/g, '[numero]')
      .replace(/\s+/g, ' ').trim().slice(0, 500);
  }
  function send(message, context) {
    message = clean(message);
    if (!message || seen[message]) return; // mesmo erro uma vez só por abertura
    seen[message] = 1;
    if (sent >= 10) return; sent++;
    try {
      var inApp = /BanhoAiAndroid/i.test(navigator.userAgent || '') || !!window.AndroidBridge;
      fetch('/api/logs/client', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, keepalive: true,
        body: JSON.stringify({
          source: (inApp ? 'apk' : 'site') + '/erro',
          where: location.pathname,
          message: message,
          context: clean(context)
        })
      }).catch(function () {});
    } catch (e) {}
  }
  window.addEventListener('error', function (e) {
    send('Erro na tela: ' + (e.message || 'erro sem detalhe'), (e.filename || '') + ':' + (e.lineno || ''));
  });
  window.addEventListener('unhandledrejection', function (e) {
    var r = e && e.reason;
    send('Erro não tratado: ' + ((r && r.message) || (typeof r === 'string' ? r : 'promessa rejeitada sem detalhe')),
      (r && r.stack ? String(r.stack).split('\n')[1] || '' : ''));
  });
  // Chamadas ao servidor: só falha/recusa entra (sucesso é uso normal).
  // A conexão de espera cai e reconecta sozinha de propósito: não é erro.
  var _fetch = window.fetch;
  window.fetch = function (input, opts) {
    var url = typeof input === 'string' ? input : (input && input.url) || '';
    var path = url.split('?')[0];
    var method = (opts && opts.method) || 'GET';
    var isLog = path.indexOf('/api/logs/client') !== -1;
    var isWait = path.indexOf('wait-appointments') !== -1;
    var isApi = path.indexOf('/api/') !== -1;
    return _fetch.apply(this, arguments).then(function (res) {
      try {
        if (isApi && !isLog && !isWait && !res.ok && res.status !== 401) {
          res.clone().json().then(function (d) {
            send('Servidor recusou ' + method + ' ' + path + ' (' + res.status + ')',
              (d && (d.error || d.message)) || '');
          }).catch(function () { send('Servidor recusou ' + method + ' ' + path + ' (' + res.status + ')', ''); });
        }
      } catch (e) {}
      return res;
    }, function (err) {
      if (isApi && !isLog && !isWait)
        send('Sem comunicação com o servidor em ' + method + ' ' + path, (err && err.message) || '');
      throw err;
    });
  };
})();
