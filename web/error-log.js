// BanhoAí — log completo de ações e erros pro painel admin.
// Registra cliques, envios de formulário, chamadas importantes e erros.
// NUNCA envia senha, CPF, telefone ou valor digitado em campo.
(function () {
  var sent = 0;
  function clean(v) {
    return String(v == null ? '' : v)
      .replace(/[\w.+-]+@[\w-]+\.[\w.]+/g, '[email]')
      .replace(/\d{3}\.?\d{3}\.?\d{3}-?\d{2}/g, '[cpf]')
      .replace(/\(?\d{2}\)?\s?9?\d{4}-?\d{4}/g, '[telefone]')
      .replace(/\b\d{8,}\b/g, '[numero]')
      .replace(/\s+/g, ' ').trim().slice(0, 500);
  }
  function send(kind, message, context) {
    if (sent >= 120) return; sent++;
    try {
      var inApp = /BanhoAiAndroid/i.test(navigator.userAgent || '') || !!window.AndroidBridge;
      fetch('/api/logs/client', {
        method: 'POST', headers: { 'Content-Type': 'application/json' }, keepalive: true,
        body: JSON.stringify({
          source: (inApp ? 'apk' : 'site') + '/' + kind,
          where: location.pathname,
          message: clean(message),
          context: clean(context)
        })
      }).catch(function () {});
    } catch (e) {}
  }
  window.banhoLog = send;
  // Cliques em botões e links (só o rótulo, nunca o que foi digitado)
  document.addEventListener('click', function (e) {
    var el = e.target && e.target.closest ? e.target.closest('button,a,[onclick]') : null;
    if (!el) return;
    var label = clean(el.innerText || el.textContent || el.id || el.tagName).slice(0, 80);
    if (!label) return;
    var dest = '';
    if (el.tagName === 'A' && el.href) { try { dest = ' -> ' + new URL(el.href).pathname; } catch (_) {} }
    send('clique', 'Clicou: ' + label + dest, el.id ? '#' + el.id : '');
  }, true);
  // Envios de formulário
  document.addEventListener('submit', function (e) {
    send('acao', 'Enviou formulário: ' + (e.target.id || 'formulário'), '');
  }, true);
  window.addEventListener('error', function (e) {
    send('erro', 'Erro na tela: ' + (e.message || 'erro sem detalhe'), (e.filename || '') + ':' + (e.lineno || ''));
  });
  window.addEventListener('unhandledrejection', function (e) {
    var r = e && e.reason;
    send('erro', 'Erro não tratado: ' + ((r && r.message) || (typeof r === 'string' ? r : 'promessa rejeitada sem detalhe')),
      (r && r.stack ? String(r.stack).split('\n')[1] || '' : ''));
  });
  window.addEventListener('offline', function () { send('erro', 'Celular ficou sem internet', ''); });
  // Chamadas ao servidor: sucesso das importantes + toda falha
  var KEY = ['/api/auth/register-now', '/api/login', '/api/auth/login', '/api/admin/login',
    '/api/payments/confirm', '/api/auth/upgrade', '/api/auth/reset-password'];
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
        if (isApi && !isLog && !isWait) {
          if (!res.ok) {
            res.clone().json().then(function (d) {
              send('erro', 'Servidor recusou ' + method + ' ' + path + ' (' + res.status + ')',
                (d && (d.error || d.message)) || '');
            }).catch(function () { send('erro', 'Servidor recusou ' + method + ' ' + path + ' (' + res.status + ')', ''); });
          } else if (KEY.indexOf(path) !== -1 || (method === 'POST' && path.indexOf('/appointments') !== -1)) {
            send('acao', 'Servidor OK: ' + method + ' ' + path + ' (' + res.status + ')', '');
          }
        }
      } catch (e) {}
      return res;
    }, function (err) {
      if (isApi && !isLog && !isWait)
        send('erro', 'Sem comunicação com o servidor em ' + method + ' ' + path, (err && err.message) || '');
      throw err;
    });
  };
})();
