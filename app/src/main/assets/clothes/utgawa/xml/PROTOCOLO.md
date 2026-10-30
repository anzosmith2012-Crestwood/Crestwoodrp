# Protocolo APK ⇄ Gamemode — UTGAWA CUSTOM

Para funcionar no SA-MP padrão, a conversa usa só recursos nativos e não precisa de plugin.

- **Servidor → APK:** mensagem de chat que começa com `#CS#`, enviada com cor transparente (`0xFFFFFF00`). O APK lê a mensagem e **não mostra no chat**.
- **APK → servidor:** comando de chat `/csapk ...`, que o APK envia sozinho, sem aparecer para o jogador.

Se o seu APK já tem RPC próprio, troque só as funções `CS_Apk()` (envio) e o bloco `/csapk` em `OnPlayerCommandText` (recebimento). O conteúdo das mensagens continua o mesmo.

## Servidor → APK

| Mensagem | Quando | O APK faz |
|---|---|---|
| `#CS#HELLO|1` | quando o jogador conecta | responde `/csapk HELLO 1`; a partir daí o servidor usa o modo APK em vez dos diálogos |
| `#CS#OPEN|<loja>|<genero>|<dinheiro>` | ao pisar no pickup de uma loja, ou quando a criação de personagem começa | abre `cs_editor` (ou `cs_genero` se `loja = criacao` e o personagem ainda não existe). `loja`: `criacao`, `roupas`, `acessorios`, `barbearia`, `tatuagem`. `genero`: 0 homem, 1 mulher |
| `#CS#OWN|id,id,...` … `#CS#OWN|id,...|FIM` | antes do OPEN | lista de itens já comprados (mostrar como "COMPRADO", preço 0) |
| `#CS#LOOK|<playerid>|<genero>|<n>/<total>|id,id,...` | ao spawnar, ao entrar na área de visão, ao provar/comprar | junta as partes 1..total e aplica o visual no ped daquele `playerid` (veja "Montagem") |
| `#CS#MSG|OK|texto` / `#CS#MSG|ERRO|texto` | depois de comprar | mostra um aviso |
| `#CS#CLOSE` | quando sai da loja | fecha a interface |

## APK → servidor

| Comando | Significado |
|---|---|
| `/csapk HELLO 1` | o cliente tem o APK |
| `/csapk GENDER 0` ou `1` | só na criação: escolhe homem ou mulher (o servidor troca a skin e reseta o visual) |
| `/csapk ADD id id id` | provar itens; cabem vários por comando, até 128 caracteres. O servidor confere se o item é do gênero e se aquela loja vende |
| `/csapk DEL <slot>` | tirar a peça do slot (o número do slot está na tabela abaixo) |
| `/csapk RESET` | desfaz o que provou e volta ao visual salvo |
| `/csapk BUY` | finaliza: cobra o carrinho, salva e fecha (na criação, conclui o personagem) |
| `/csapk CLOSE` | sai sem comprar (não funciona na criação: o personagem precisa ser finalizado) |

Preço e dinheiro são **sempre** conferidos pelo servidor; o APK só mostra.

O carrinho é a soma dos itens provados que o jogador ainda não tem, usando o preço da loja onde ele está.

## Slots

| # | slot | # | slot | # | slot |
|---|---|---|---|---|---|
| 0 | t-shirts | 8 | ear | 16 | tattooarml |
| 1 | pants | 9 | backpack | 17 | tattooarmr |
| 2 | boot | 10 | hairs | 18 | tattoolegl |
| 3 | hat | 11 | beards | 19 | tattoolegr |
| 4 | glasse | 12 | eyebrown | 20 | tattootorsofront |
| 5 | mask | 13 | makeup | 21 | tattootorsoback |
| 6 | necklace | 14 | tattooshoulderl | 22 | head (rosto 1–5) |
| 7 | clock | 15 | tattooshoulderr | 23 | tone (tom de pele 1–6) |

## Catálogo (`catalogo_male.xml` / `catalogo_female.xml`)

- `<corpo><grupo nome malhas>`: grupos do corpo, com os nomes dos materiais do DFF.
- `<tons><tom n cabeca><parte grupo tex>`: textura de cada grupo em cada tom de pele.
- `<item id slot nome rotulo tex malha|malhas estilo cor valor>`: cada peça.
  - `<aplica>` lista as partes do corpo que a peça deixa à mostra.
  - `<remove>` lista as partes que a peça esconde.
  - `<bloqueadoPor>` (só em tatuagens) lista as roupas que cobrem a tatuagem.
- `<lojas><loja id><categoria nome icone><sub nome><e item preco>`: o que cada loja vende e por quanto.
- `<padrao itens>`: visual inicial.
- `tex="cs7_tshirts:tshirts_2_26"` significa a textura `tshirts_2_26` dentro de `modelos/roupas/cs7_tshirts.txd`.
- `tex=""` significa usar a textura original que já está em `male.txd` / `female.txd`.

Os **ids** de item são os mesmos no XML e na gamemode (`cs_itens.inc`).

## Montagem do visual

O ped (`male.dff` / `female.dff`) tem **todas** as peças dentro dele, uma por material. Para montar:

1. Junte os ids recebidos no `LOOK`.
2. Chame `plan(ids)`, que está implementado em `referencia_java/CustomLook.java` (Java puro, testado igual ao jogo original).
3. O resultado é `malha → "txd:textura"`:
   - toda malha que **está** no resultado fica visível, com a textura indicada;
   - toda malha que **não está** fica escondida (alpha 0).

Isso é o mesmo que o sistema original fazia no MTA com shaders de troca de textura.

O APK precisa carregar os TXD de `modelos/roupas/` (DXT1/DXT5 com mipmaps, máx. 256 px). Se o APK usar outro formato de textura (ETC/ASTC), basta converter esses TXD com a ferramenta que vocês já usam.
