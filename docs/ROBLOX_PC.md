# Roblox de PC no PocketPC

## Resumo

O PocketPC executa programas Windows por PRoot + Box64 + Wine. O Roblox Player para
Windows não roda nesse caminho por decisão da própria Roblox, não por falta de um
recurso do PocketPC:

- O cliente Windows de 64 bits traz o anti-cheat Hyperion (Byfron), que recusa rodar
  sob Wine. Um funcionário da Roblox respondeu no Developer Forum que até o suporte a
  Wine é difícil por causa do anti-cheat:
  https://devforum.roblox.com/t/the-new-roblox-64-bit-byfron-client-forbids-wine-users-from-using-it-most-likely-unintentional/2305528
- Desde 7 de agosto de 2025 a Roblox desconecta jogadores detectados em emuladores de
  terceiros, salvo quem tem permissão de edição/teste na experiência:
  https://devforum.roblox.com/t/an-update-on-using-third-party-emulators/3867040

## O que o PocketPC faz

- Runtimes mostra um cartão "Roblox" com esse aviso e um botão que abre o app oficial
  Roblox para Android (`com.roblox.client`), ou a página dele na Play Store quando não
  está instalado.
- `RobloxLaunchReadiness.publisherBlocker` registra o bloqueio da Roblox separado dos
  gates do runtime. A pesquisa de runtime continua possível, mas a interface não promete
  o Roblox de PC.

## Estado de evidência

- Roblox Player Windows no PocketPC: BLOCKED (anti-cheat e política da Roblox).
- Roblox Studio Windows no PocketPC: UNKNOWN. Não há execução física registrada.
- Abrir o Roblox Android pelo PocketPC: IMPLEMENTED, PHYSICAL pendente.
