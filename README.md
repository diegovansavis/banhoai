# BanhoAí 🐾

**A agenda de banho e tosa do seu pet shop** — agendamento pelo link, táxi dog,
aviso na hora no celular e WhatsApp com mensagem pronta. Sem caderno e sem
perder tutor no WhatsApp.

🌐 **Site e download do aplicativo:** https://banhoai.diegovansaviscabal.workers.dev
📱 **APK Android:** https://banhoai.diegovansaviscabal.workers.dev/BanhoAi.apk

## O que ele faz

- **Link de agendamento do pet shop** — o tutor escolhe serviço (banho, tosa,
  banho + tosa, hidratação, unha), porte do pet, dia e horário, e pode pedir
  **táxi dog** (buscar em casa) já deixando o endereço.
- **Aviso na hora** — agendou pelo link, o celular do pet shop toca em looping,
  vibrando, mesmo com a tela bloqueada, até aceitar ou recusar.
- **Etapas do dia** — aguardando → no banho → na tosa → pronto, num toque.
- **WhatsApp pronto** — confirmar, buscar o pet, "pet pronto" e lembrete de
  retorno com mensagem pronta pra tocar em enviar (sem API oficial).
- **Robozinho assistente** com o resumo do dia e dicas.
- **Teste grátis de 7 dias** e depois **Pro por R$ 19,90 a cada 30 dias**
  (Pix ou cartão via InfinitePay, sem fidelidade e sem renovação automática).
- Atualização automática do aplicativo, tutorial guiado e log de erros.

## Tecnologia

- **Android nativo em Kotlin** (WebView + serviço de aviso em primeiro plano),
  APK leve com atualização automática — código em `android/`.
- **Backend gratuito na Cloudflare** (Worker + D1) — código em `worker.js`,
  páginas em `web/`, publicação com `node deploy.mjs`.
- Pagamento Pro via InfinitePay Checkout Integrado, liberado só após
  confirmação no `payment_check`.

## Créditos

Feito por **Diego Vansavis** com a **IA Muse**. 🐾
