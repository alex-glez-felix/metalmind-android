# metalmind-android

App de Android para **capturar notas rápido** en un vault de [Metalmind](https://github.com/alex-glez-felix/metalmind) y **consultarlas** sin abrir la laptop.

El icono abre [Inicio](#inicio): tus notas fijadas y las recientes, con un panel lateral para ir por carpetas y tags. El widget, el tile de Ajustes rápidos y *Compartir* abren directo el campo de texto con el teclado arriba: escribes, guardas, y queda lista para la siguiente. Las notas se leen aquí y, si lo permites, se [editan](#editar-una-nota) y se mandan a la [papelera](#mandar-una-nota-a-la-papelera); renombrarlas o moverlas se hace en el escritorio.

No sincroniza nada por su cuenta: escribe cada captura como un archivo `.md` **nuevo** en una carpeta del vault, y la sincronización la hace la herramienta que ya uses (Syncthing, git). Mientras no enciendas *Permitir modificar notas*, nunca cambia un archivo que ya existe, así que no provoca conflictos. Sin tags, la nota cae al buzón.

Sin cuentas, sin servidores, sin red, sin analítica: la carpeta se abre con el selector del sistema. El único permiso es el micrófono, para las notas de voz, y se pide al tocarlo.

## Cómo se guardan las notas

- **Nombre**: igual que `metalmind add` (salvo si una [plantilla](#plantillas) lo pide). La primera línea con letras o números, en minúsculas y con las palabras unidas por `-`, con acentos y otros alfabetos tal cual, hasta 50 caracteres sin cortar palabras: `Reunión del lunes` → `reunión-del-lunes.md`. Todo lo que no es letra o número separa palabras, así que el nombre nunca lleva `/ \ : * ? " < > |`.
- **Sin letras ni números** (solo emoji o puntuación): la fecha y la hora, `2026-10-18-090507.md`.
- **Si el nombre ya existe**: `idea-2.md`, `idea-3.md`, … Nunca se pisa una nota. Los nombres se comparan sin distinguir mayúsculas.
- **Contenido**: el texto tal cual, markdown plano, sin frontmatter. Los saltos de línea del final se juntan en uno.

## Uso

1. La primera vez, toca **Elegir carpeta del vault** y elige la carpeta donde quieres las capturas (la raíz del vault u otra dentro de él). El permiso queda guardado. Las notas de voz dejan su audio en `recordings/` dentro de esa carpeta.
2. En Inicio, toca **+** para escribir una nota. `Enter` escribe un salto de línea; se guarda con el botón o, con teclado físico, con `Ctrl+Enter`. Con el teléfono acostado y el teclado abierto, todo va en una sola barra para que se vea lo que escribes: el formato, la plantilla, la voz, la búsqueda y guardar. Al cerrar el teclado vuelve la de arriba.
3. Para cambiar de carpeta: el panel lateral → **Ajustes** → **Cambiar carpeta**.

### Inicio

- **Nota de hoy**, siempre arriba: la abre o la empieza. Ver [Nota del día](#nota-del-día).
- **Fijadas** arriba y, debajo, las 50 notas que cambiaron hace menos, sin las páginas de tag: título, el principio del texto (sin frontmatter ni marcas de markdown), carpeta y fecha. Si la primera línea solo repite el título, el fragmento empieza en la siguiente.
- **Fijar**: mantén pulsada una nota de cualquier lista, o toca la chincheta con la nota abierta. Igual para quitarla. Las fijadas se guardan en la app, por la ruta de la nota, nunca en el vault: no se sincronizan, y si la nota se renombra o se mueve hay que fijarla otra vez. Una que ya no está no se ve; si vuelve, sigue fijada.
- **Copia en conflicto**: así se marca en las listas la copia que Syncthing guarda (`nota.sync-conflict-….md`) cuando una nota cambia en dos equipos antes de sincronizar. Con la nota abierta desde Inicio o una lista, el aviso ⚠ lleva a sus copias, y con una copia abierta, a la nota. La app no las junta: eso se hace en el escritorio.
- **+** abre la captura y la **lupa**, la búsqueda. Mantén pulsado **+** para empezar con una [plantilla](#plantillas).
- **Panel lateral** (☰, o arrastra desde el borde):
  - **Buzón**: las notas sin tags, como en Metalmind. Las páginas de tag (`tags/<nombre>.md`) no cuentan.
  - **Todas las notas**.
  - **Carpetas**, plegables. El número y la lista incluyen las subcarpetas. Las que no tienen notas (`recordings/`, por ejemplo) no salen.
  - **Tags**, de los que están en más notas a los que menos, con las mismas reglas que las [sugerencias](#tags), con su [color e ícono](#color-ícono-alias-y-padres-de-un-tag). Los que cuelgan de otro van dentro de él, plegados. El **+** crea uno.
  - **Plantillas**: tocar una empieza una nota con ella, y el **+** escribe una [plantilla nueva](#plantillas).
  - Tocar el encabezado de **Carpetas** o de **Tags** pliega la sección entera. La app recuerda cómo quedaron.
  - **Ajustes**: la carpeta del vault, la de [plantillas](#plantillas), los [colores](#colores), el [texto](#texto-y-el-archivo-del-vault) y qué se ve **al abrir la app** desde su icono, *Inicio* o *Captura*.
- **Atrás** deshace el camino: de la nota a la lista de donde vino, de ahí a Inicio, y de Inicio afuera. Los `[[links]]` y `#tags` de una nota se deshacen uno a uno.

Al abrir se ve lo que hay en la caché de la app y después se releen solo las notas que cambiaron.

**La captura y Atrás.** Abierta con **+**, Atrás vuelve a Inicio. Abierta directo (widget, tile, o *Al abrir la app: Captura*), Atrás vuelve a donde estabas y la casa de arriba lleva a Inicio. Lo escrito sin guardar queda como borrador en la app y sigue ahí la próxima vez que se abre la captura; lo que llega por *Compartir* no toca ese borrador ni se guarda en él.

Si sales de la app y vuelves por el icono, sigue donde la dejaste. Tras 5 minutos fuera, una captura sin nada escrito deja su lugar a la pantalla elegida en Ajustes.

### Plantillas

Las mismas del escritorio: notas `.md` en la carpeta `plantillas/` del vault, con subcarpetas si se quiere. Llegan al teléfono con la sincronización.

- **Elegir una**: mantén pulsado **+** en Inicio, o toca la hoja en la barra de la captura. La fecha y la hora se llenan solas y el cursor queda en la primera sección vacía, como en el escritorio.
- **El nombre**: si la plantilla usa `{{title}}`, se pide antes, y es también el nombre del archivo tal como se escribe: `Backend senior` → `Backend senior.md`, en la misma carpeta que las capturas. Mientras tanto se ve arriba. Si la plantilla no lo usa, el nombre sale del texto, como en cualquier captura.
- **Si ya había algo escrito**, no se pierde: queda dentro de la plantilla, donde iría el cursor (como `metalmind add --template`), y se puede *Deshacer*. Si ya tenía propiedades entre rayas `---`, por ejemplo de otra plantilla, quedan arriba con las de la nueva: los tags se suman y, si una propiedad está en las dos, vale la escrita.
- **Cambiar de idea**: con la plantilla recién puesta, elegir otra la reemplaza, y salir sin escribir nada no la deja de borrador.

| Variable | Da |
| --- | --- |
| `{{title}}` | El nombre de la nota |
| `{{date}}`, `{{time}}` | `2026-10-26`, `15:30` |
| `{{date:FORMATO}}`, `{{time:FORMATO}}` | Otra forma: `{{date:dddd D [de] MMMM}}` da `lunes 26 de octubre` |

Los códigos de formato son los de [Metalmind](https://github.com/alex-glez-felix/metalmind/blob/main/docs/plantillas.md). Lo que esté mal escrito se queda tal cual, y se avisa.

La carpeta se cambia en **Ajustes** → **Plantillas**: si en el escritorio cambiaste `templates_folder`, pon la misma, porque esa configuración no se sincroniza. Si en la app elegiste una subcarpeta del vault, las plantillas tienen que estar dentro de ella. Por ahora las plantillas también salen como notas en las listas y los conteos, igual que en el escritorio.

**Escribir una plantilla nueva**: en el panel lateral, el **+** de *Plantillas*. Pide el nombre y abre la pantalla de la captura, con *Nombre*, *Fecha* y *Hora* sobre el teclado para poner `{{title}}`, `{{date}}` y `{{time}}` donde está el cursor. Se guarda en la carpeta de plantillas, que se crea si falta; si ya hay una con ese nombre, avisa y no la pisa. Cambiar una que ya existe se hace en el escritorio.

**La plantilla de un tag** es la misma del escritorio: `template: reunion` en `tags/reunion.md`. Se elige al [personalizar el tag](#color-ícono-alias-y-padres-de-un-tag).

- El **+** en la lista de ese tag empieza la nota con su plantilla y con el tag en `tags:`. Si había algo sin guardar en la captura, sale eso y la plantilla no se pone sola. Si la plantilla ya no está, lo dice y la captura empieza vacía.
- En la lista de plantillas, cada una dice qué tags la piden. Al elegirla a mano, la nota lleva el tag solo si la pide **uno**; si la piden varios, ninguno, porque sería adivinar.
- Un tag no hereda la plantilla de los tags en los que está, y la nota del día no lleva ninguno de estos tags.

### Nota del día

**Nota de hoy**, arriba en Inicio, abre la de hoy en el [editor](#editar-una-nota), con el cursor al final. Si todavía no existe, abre la captura con su plantilla y el archivo se crea **al guardar**: sin escribir nada no queda una nota vacía, tampoco si la plantilla ya trae texto. Hoy es el día en la zona horaria del teléfono.

- **Seguir escribiendo en la que ya existe** necesita *Permitir modificar notas*. Con el ajuste apagado se abre para leer, con un botón que lleva a él.
- **Lo que quede sin guardar** sigue ahí, con *Sin guardar* en Inicio, y se guarda en el día en que se empezó, aunque ya sea otro.
- **Si la nota llega de otro equipo mientras escribes**, no se pisa ni se crea otra: toca *Nota de hoy* y lo escrito está al pie de la que llegó, para que lo guardes.

La carpeta, el nombre y la plantilla se cambian en Ajustes. De fábrica son los de `daily` en el escritorio: `diario/`, `YYYY-MM-DD` y sin plantilla, con los mismos códigos de fecha que las [plantillas](#plantillas); un `/` hace subcarpetas (`YYYY/MM/DD`). Esa configuración no se sincroniza: si la cambias en un lado, cámbiala en el otro. En el escritorio la nota del día viene apagada (`daily.enabled`); aquí la fila está siempre. Un nombre con `:` u otro carácter que Android no admite no se puede usar aquí.

### Tags

Sin tags, la nota cae al buzón. Para ponerle uno, escribe `#`: sobre el teclado aparecen los tags del vault, de los que están en más notas a los que menos, filtrados por lo que vas escribiendo (`#ru` → `#Rust`). Tocar uno escribe su forma más usada en el vault, así no nacen variantes (`#rust` y `#Rust` son el mismo tag).

Los tags salen de los `.md` de la carpeta elegida y sus subcarpetas, con las reglas de Metalmind: `#tag` al inicio de línea o tras un espacio (fuera de código y comentarios) y `tags:` del frontmatter. Para que estén todos, elige la raíz del vault. La primera vez se leen todas las notas; después la app guarda lo leído en su caché (nunca en el vault) y solo relee las que cambiaron.

**Crear un tag** antes de usarlo: en el panel lateral, el **+** de *Tags*. Crea su página, `tags/<nombre>.md`, vacía como la crea el escritorio, y desde entonces el tag sale en el panel y en las sugerencias aunque no lo lleve ninguna nota. Si ya existe, con otras mayúsculas o como alias de otro, lo dice y lleva a él. Las páginas van en `tags_folder` de `.metalmind/config.yaml` si el vault la tiene (el escritorio todavía no lee esa clave: usa siempre `tags/`).

#### Color, ícono, alias y padres de un tag

**Para cambiarlos**, mantén pulsado un tag en el panel lateral, o toca la paleta en la lista de sus notas. Al crear uno, *Color e ícono…* los pide de una vez; con el nombre basta. Se cambia solo lo que toques, y todo de una sola escritura:

- Si el tag no tiene página, se crea. Si ya tiene, es una nota más: hace falta [Permitir modificar notas](#editar-una-nota).
- El resto de la página queda byte a byte, con tus comentarios. Si su YAML está roto o escrito como `{color: rojo}`, no se toca y lo dice: hay que arreglarlo en el editor.
- Si ese mismo campo cambió en otro equipo mientras elegías, no lo pisa: enseña lo nuevo para que guardes otra vez.
- Un alias que ya es otro tag con página, o alias de otro, no se puede usar. Uno que ya se escribe en notas sí, y avisa: pasan a contar aquí, sin tocarlas.
- Un tag no puede ir dentro de sí mismo. Si un padre cierra una vuelta más larga, se ve el camino y se puede guardar, como en el escritorio.

Los dice el frontmatter de su página, el mismo que lee el escritorio:

```yaml
---
color: naranja          # o "#d97706", siempre entre comillas
icon: tabler:book       # o un emoji: 🦀
aliases: [rs, rustlang]
parents: [lenguajes]
---
```

- **Color**: en el panel, en las sugerencias y en los tags de las notas. Con nombre: `rojo`, `naranja`, `amarillo`, `verde`, `cian`, `azul`, `morado`, `rosa` y `gris`. Los que tiene el tema elegido salen de sus `board_color`. Si un color no se leería sobre el fondo, se aclara u oscurece lo justo; y si es un fondo (el panel, un resaltado) el que no dejaría leer el texto, se acerca al de la pantalla. Un nombre que no está en la lista deja el color de siempre.
- **Ícono**: en el panel, en las sugerencias y en los tags del frontmatter de una nota (en medio del texto, solo el color). Un emoji o uno de los 6257 de [Tabler](https://tabler.io/icons), `tabler:nombre`, con los rellenos como `tabler:book-filled`. Si el ícono no existe o es de otro set, se ve `#` en el panel.
- **Alias**: `#rs` y `#rust` son el mismo tag en las listas, los conteos y la búsqueda. Al escribir `#rs` se ofrece *#rust (rs)* y se escribe `#rust`. No aplica un alias que tiene página propia o que declaran dos tags.
- **Plantilla**: con la que empiezan sus [notas nuevas](#plantillas).
- **Padres**: `#lenguajes` trae también las notas de `#rust` y las de lo que cuelgue de él. En el panel, un tag con varios padres sale bajo cada uno, y una vuelta (`a` dentro de `b` dentro de `a`) se corta donde se repite.

Con el YAML roto, la página solo dice que el tag existe. Buscar un `#tag` no trae páginas de tag; buscar por su texto, sí.

### Links

Para enlazar otra nota, escribe `[[`: sobre el teclado aparecen las notas del vault, las que cambiaron hace menos primero, filtradas por lo que vas escribiendo sin distinguir mayúsculas ni acentos (`[[reu` → *Reunión del lunes*). Primero las que empiezan así, después las que lo tienen en el nombre y al final en la carpeta (`[[proy` → las de `proyectos/`). Si dos notas se llaman igual, debajo del nombre sale su carpeta.

Tocar una escribe `[[nombre]]` como lo escribe Metalmind: solo el nombre si basta para llegar a esa nota, y si no, con las carpetas que hagan falta (`[[proyectos/rust]]`). Se cuenta desde la carpeta elegida, así que para que los nombres sean los del vault, elige la raíz. Las notas cuyo nombre lleva `[`, `]`, `|` o `#` no salen: un `[[link]]` no puede nombrarlas.

### Formato

Sobre el teclado hay una barra con negrita, cursiva, lista, checkbox y código. Escribe markdown plano (`**negrita**`, `*cursiva*`, `- `, `- [ ] `, `` `código` ``), así que la nota queda igual en el escritorio:

- **Negrita, cursiva y código** envuelven lo seleccionado; con varias líneas, el código va en un bloque ```` ``` ````. Si lo seleccionado ya tiene ese formato (o una parte), lo quitan. Sin selección escriben el par de marcas con el cursor en medio, y al tocar otra vez el cursor sale del par para seguir escribiendo sin formato.
- **Lista y checkbox** se ponen al inicio del renglón (o de todos los seleccionados), y tocar otra vez los quita. Una lista pasa a checkbox y al revés. Con el cursor al final de un elemento, empiezan otro debajo, igual que `Enter`; tocar otra vez en ese elemento vacío lo borra. Para quitarle la marca a un elemento con texto, pon el cursor dentro del renglón.
- `Enter` tras un elemento empieza otro igual (en una lista con números, el que sigue), y en uno vacío termina la lista. Vale con el teclado en pantalla y con uno físico.

| Atajo | Formato |
| --- | --- |
| `Ctrl+B` | Negrita |
| `Ctrl+I` | Cursiva |
| `Ctrl+E` | Código |
| `Ctrl+Shift+8` | Lista |
| `Ctrl+Shift+9` | Checkbox |

### Buscar

Toca la lupa, en Inicio o en la captura (con teclado físico, `Ctrl+K`). Los resultados salen conforme escribes:

- Cada palabra tiene que estar en el título (el nombre del archivo) o en el texto de la nota, en cualquier orden y sin distinguir mayúsculas ni acentos: `reunion lunes` encuentra *Reunión del lunes*. El frontmatter no se busca.
- `#tag` deja solo las notas con ese tag, con las mismas reglas que las sugerencias (`#rust` es `#Rust`, en el texto o en `tags:`). Al escribir `#` aparecen los tags del vault, como en la captura. Se combina con palabras: `#rust async`.
- Primero las notas con lo buscado en el título; después, las más recientes. Sin nada escrito, las últimas que cambiaron.
- Cada resultado muestra la línea donde está lo buscado, resaltado y sin marcas de markdown, como en Inicio. Si está en algo que no se lee (la dirección de un link, un comentario `%% %%`), la línea sale tal cual.
- `↓` y `↑` marcan un resultado y `Enter` lo abre (sin marcar, el primero); `Esc` vuelve.

Se busca en lo que la app ya tiene en su caché (la misma de los tags, que ahora guarda también el texto), así que escribir no relee el vault: al abrir la búsqueda solo se releen las notas que cambiaron.

Tocar un resultado abre la nota para [leerla](#leer-una-nota). Atrás, o `Esc`, vuelve a la nota anterior y luego a la búsqueda; `Ctrl+K` vuelve directo a la búsqueda.

### Leer una nota

Las notas se abren para leer, con el markdown renderizado como en la vista de lectura de Obsidian: encabezados, **negrita**, *cursiva*, ~~tachado~~, `==resaltado==`, código, listas, citas y líneas horizontales; los comentarios `%% %%` no se ven y el HTML se muestra tal cual. Cada línea de la nota es una línea en pantalla, como se escribió. Lo que está a medias (una tabla sin su separadora, una valla sin cerrar) se ve como está escrito.

- **Tablas**: con la alineación de cada columna (`:--`, `:-:`, `--:`) y formato, links y `<br>` dentro de las celdas. Si no caben, se desplazan de lado. Son las mismas que reconoce Metalmind: un `|` escapado (`\|`) o dentro de código, de una fórmula o de un `[[link|alias]]` no separa celdas.
- **Tareas**: una casilla marcada con lo que sea (`[x]`, `[-]`) cuenta como hecha, como en Obsidian. **Toca una para marcarla o desmarcarla**: cambia solo esa marca en el archivo. Necesita [Permitir modificar notas](#editar-una-nota). Si la nota cambió en otro equipo desde que la abriste, no marca nada y lo dice: la que tocaste podría ser otra.
- **Citas y callouts**, anidados, con el color y el icono de cada tipo. Los plegables (`> [!note]-`) se ven abiertos.
- **Código**: las líneas largas no se parten, se desplazan de lado. El botón lo copia entero.
- **Imágenes** del vault: `![[foto.png]]`, `![[foto.png|300]]` (el ancho) y `![texto](fotos/foto.png)`. Se buscan por nombre o ruta, como los links, y desde la carpeta de la nota con `./` o `../`. En medio de un texto queda su nombre y la imagen va debajo del renglón. Las `svg` no se pueden mostrar, y las de internet (`![](https://…)`) son un link: la app no tiene red.
- **Fórmulas** LaTeX, `$…$` en el texto y `$$…$$` en bloque, compuestas en el teléfono con [RaTeX](https://github.com/erweixin/RaTeX), el mismo motor que usa Metalmind. Las reglas también son las suyas: `$` no abre si lo sigue un espacio, ni cierra si lo precede un espacio o lo sigue un número, así que `$20 y $30` son precios. Lo único distinto: el `$` de `US$ 5` nunca cierra una fórmula. Una fórmula con un error se ve como está escrita.
- **Índice** (el botón de la lista, arriba): los encabezados de la nota; tocar uno lleva a él. No sale si hay menos de dos. Un link a un título de la misma nota (`[[#Título]]`) también lleva a él.
- **Quién la enlaza**: al final, las notas con algún link a esta y el renglón donde está. Tocar una la abre y Atrás vuelve al mismo sitio. Cuentan los mismos links que se pueden tocar, con las mismas reglas (los del frontmatter, no).
- Un `#tag` busca las notas con ese tag.
- Un `[[link]]` (o `[texto](otra-nota.md)`) abre la nota a la que apunta, por nombre o ruta, sin distinguir mayúsculas. Con `./` o `../` es desde la carpeta de la nota, y con `/`, desde la carpeta elegida: si ahí no hay ninguna, lo dice y no abre otra con el mismo nombre. Con alias (`[[nota|texto]]`) se ve el alias.
- Los links a la web (`[texto](https://…)`, `<https://…>` o una URL suelta) se abren en el navegador.
- El texto se puede seleccionar y copiar (sin las marcas de markdown; una fórmula se copia como su LaTeX). Una selección no pasa de lo que cabe en pantalla: al alejarse de donde empieza, se pierde.

### Editar una nota

El **lápiz** de una nota abierta la edita entera, por donde la estabas leyendo, con el markdown a la vista y las mismas sugerencias, listas y formato que la captura. Se puede deshacer y rehacer con los botones o con `Ctrl+Z` y `Ctrl+Shift+Z`, mientras la nota siga abierta. Hace falta encender **Ajustes → Permitir modificar notas**, que viene apagado; si no lo está, el mismo botón lo explica y lleva ahí.

- **Se guarda al salir** de la nota o de la app, y con **✓** (o `Ctrl+S`) sin salir. No a cada tecla: así, si llega un cambio de otro equipo mientras escribes, Syncthing lo entrega limpio y lo junta la app, en vez de dejar una copia en conflicto.
- **Si la nota cambió por fuera**, se juntan los dos cambios cuando no se tocan, y lo dice; *Separar* devuelve la nota a como llegó y deja lo tuyo sin guardar, con lo que hayas escrito después. Si los dos cambiaron lo mismo, no se escribe nada: se ven solo esos lugares, con las dos versiones, y eliges una o las dos. También puedes dejarlo para después o guardar lo tuyo en otra nota.
- **Si la nota se borró** mientras la editabas, no reaparece sola: Inicio enseña lo que tenías escrito y ofrece guardarlo como nota nueva.
- **Lo escrito no se pierde**: vive en la app hasta comprobar que está en el archivo. Una nota con algo así dice *Sin guardar* en las listas, y abrirla vuelve al editor donde estabas. *Descartar cambios*, en el menú, lo olvida. Si el teléfono no tiene espacio ni para eso, el editor no se cierra y deja copiarlo todo.
- **La misma nota en dos pantallas** (Inicio y la búsqueda) es un solo editor: la última que la abre se lo lleva, con lo escrito.
- **Al elegir otra carpeta**, lo que quedó sin guardar sigue a sus notas si también están ahí, por ejemplo al elegir una carpeta de más arriba. De las demás, Inicio avisa una vez y ofrece guardarlo como nota nueva; si vuelves a la carpeta de antes, ahí sigue.
- **Lo que no tocas queda byte a byte**: saltos de línea, acentos y BOM.

### Agregar al final de una nota

El **+** chico de una nota abierta es un atajo: abre un campo al pie, y lo que escribas queda al final de la nota, tal cual. Necesita el mismo ajuste.

> **Antes de usarlo con tu vault de verdad**, activa el versionado de Syncthing en la computadora **y** en el teléfono (carpeta → *Versiones de archivos*). Viene apagado, y sin él no hay cómo recuperar la versión anterior de una nota. Si quieres probar antes, hazlo en una carpeta aparte.

- **No depende de lo que ves**: se agrega a la nota como esté en ese momento, aunque haya cambiado por fuera. Lo que ya decía queda byte por byte.
- **Lo escrito no se pierde**: Atrás lo deja de borrador en esa nota, y ahí sigue si Android cierra la app. Si se cierra justo al guardar, al volver la app completa lo que quedó a medias o te muestra lo que no alcanzó a guardar.
- **Avisa** si la nota termina en un bloque de código sin cerrar, porque lo agregado quedaría dentro.
- No modifica notas de más de 4 MB ni las que no son texto UTF-8, y nunca vuelve a crear una que se borró.
- Con el ajuste apagado, la app no escribe en ninguna nota que ya existe, ni para terminar algo pendiente: espera a que lo enciendas.

Cómo se escribe sin dañar la nota, en [docs/edicion.md](docs/edicion.md).

### Mandar una nota a la papelera

Con la nota abierta, **⋮ → Mandar a la papelera**; o mantén pulsada una nota en cualquier lista, también en los resultados de la búsqueda. Pide confirmación con su nombre, y después el aviso trae **Deshacer**. Necesita [Permitir modificar notas](#editar-una-nota).

- **No se borra**: va a `.trash/`, la misma papelera del escritorio, en la raíz de la carpeta elegida. Para que sea la del vault, elige la raíz. Si ahí ya hay una con ese nombre, queda como `nota 1.md`, `nota 2.md`, … sin pisar ninguna.
- **Deshacer** la regresa a su carpeta, fijada si lo estaba. Si en su lugar ya hay otra nota, no la pisa: lo dice, y la tuya sigue en la papelera. Cuando se va el aviso, se saca de `.trash/` con el gestor de archivos o en el escritorio.
- **Si tiene algo sin guardar**, no se manda: primero hay que guardarlo o descartarlo, y el aviso lleva a la nota. Lo que hayas empezado en *Nota de hoy* se queda ahí.
- **Si cambió mientras decidías**, tampoco: mira qué dice ahora.
- Lo que está en la papelera no sale en las listas, la búsqueda, los tags ni las carpetas. Los `[[links]]` que llevaban a la nota se quedan como están.
- **Con Syncthing**, tus otros equipos la ven como borrada. Pon `.trash` en `.stignore` para que la papelera no se sincronice.
- La app no enseña la papelera ni la vacía.

### Colores

En **Ajustes → Colores** se elige entre los colores del teléfono (los del fondo de pantalla; así viene la app), **Metalmind oscuro**, **Metalmind claro** y tus temas. Con *Un tema en claro y otro en oscuro* cambian cuando cambia el teléfono. Lo elegido se guarda en la app.

Tus temas van en `.metalmind/themes/<nombre>.yaml`, dentro del vault, con [el mismo formato que en Metalmind](https://github.com/alex-glez-felix/metalmind/blob/main/docs/config.md#temas): el archivo que ya tengas en `~/.config/metalmind/themes/` sirve copiado tal cual. Lo más corto es partir de uno de fábrica:

```yaml
# .metalmind/themes/bosque.yaml
extends: metalmind-oscuro

palette:
  bg: "#1b211c"
  blue: "#8fc7a0"

roles:
  accent: orange
```

- La app solo lee esa carpeta, nunca escribe en ella. Un cambio se ve al volver a la app.
- Se cargan y se rechazan por lo mismo que en la laptop. Si el tema elegido no carga, se usa el de fábrica (Metalmind claro para el lado claro; si no, el oscuro), y se avisa con archivo y línea: `.metalmind/themes/bosque.yaml:5:9: …`. Una clave desconocida avisa y lo demás se aplica.
- Se usan los colores, los `headings`, `text.editor` y `text.math`. El espaciado, los radios y las medidas de las partes de la ventana no: aquí manda el tamaño del teléfono.
- El formato no tiene colores para los callouts: van con `accent`, `warning`, `danger`, `text_muted` y los de la pizarra (`board_color_4` a `board_color_6`).
- Un texto que no se lee sobre su fondo (menos de 4.5:1, el mínimo de WCAG AA) se aclara u oscurece lo justo. Pasa con alguno de Metalmind claro, como el código en línea.

### Texto y el archivo del vault

En **Ajustes → Texto** se cambian el tamaño de letra de toda la app y el interlineado y el margen de las notas, con una muestra. El tamaño se suma al que ya tenga puesto Android.

Lo mismo, y el tema, se puede poner en `.metalmind/android.yaml`, dentro del vault. Las claves se llaman como en [la configuración de Metalmind](https://github.com/alex-glez-felix/metalmind/blob/main/docs/config.md); todas son opcionales:

```yaml
theme: metalmind-oscuro      # uno, telefono, o { light: metalmind-claro, dark: metalmind-oscuro }
font:
  size: 16                   # de 10 a 24; en la laptop son píxeles, aquí sp
text:
  editor:
    line_height: 1.5         # de 1 a 3, veces la letra; sin esto, el del tema
editor:
  padding:
    horizontal: 16           # de 0 a 64
```

- **Gana lo último que cambiaste**, clave por clave. Lo que eliges en Ajustes vale hasta que el archivo diga otra cosa de la que decía entonces. Debajo de cada ajuste se ve si sale del archivo, y con *Usar lo del archivo* se quita lo elegido en la app.
- Es solo para el teléfono: el escritorio no lo lee. Va aparte de `.metalmind/config.yaml`, que es del escritorio (ahí guarda las vistas) y avisaría de estas claves como desconocidas.
- La app no lo crea ni lo cambia. Un valor equivocado o una clave que el teléfono no usa se avisan con su línea, y lo demás se aplica. Si el YAML está roto, vale lo elegido en Ajustes o lo de fábrica.

### Tablet y pantallas grandes

Cuando la ventana es grande en las dos direcciones (al menos 600 × 480 dp: una tablet en cualquier orientación, o una ventana dividida que quede así de grande), la app se parte en dos paneles: la búsqueda a la izquierda y, a la derecha, la nota abierta o, si no hay ninguna, la captura. Inicio también: la lista a la izquierda y la nota a la derecha. Un teléfono, también acostado, sigue con un panel. La app no fija la orientación: al girar se reacomoda sin perder lo escrito ni la nota abierta. Con dos paneles, la lista se relee al volver a la app y al guardar, así la nota recién guardada ya sale.

Con teclado físico, en la captura con dos paneles (en un panel, `Ctrl+K`, `Enter`, `Esc` y `Ctrl+Enter` hacen lo de siempre):

| Atajo | Qué hace |
| --- | --- |
| `Ctrl+K` | Ir al campo de búsqueda |
| `↓` / `↑` | En la búsqueda, recorrer los resultados; con dos paneles, cada uno se ve a la derecha |
| `Enter` | Abrir el resultado marcado (o el primero) |
| `Esc` | Cerrar la nota (o volver a la anterior); sin nota, volver a la captura |
| `Ctrl+N` | Nota nueva: cierra la nota abierta y va a la captura |
| `Ctrl+Enter` | Guardar la captura |

### Notas de voz

El micrófono de arriba **graba siempre a un audio en el vault**, sin red y sin modelo: al detener, el audio queda en `recordings/` y la app avisa dónde (*Audio guardado en recordings/2026-11-03-091500.m4a*). El audio es la fuente de verdad; el texto se saca de él en el teléfono, con Whisper, o después, fuera del teléfono (ver [Audios pendientes](#audios-pendientes)).

- **Grabar**: pausa, sigue y *Guardar audio* (con Whisper, *Transcribir*). Hasta 10 minutos. La pantalla queda encendida mientras graba.
- **Salir de la app mientras grabas** (botón de inicio, cambiar de app, Atrás, bloquear la pantalla, una llamada, o abrir el navegador o el selector de archivos desde los ajustes de voz) detiene la grabación y guarda lo grabado en `recordings/`, igual que *Guardar audio*. No se graba en segundo plano y no se transcribe, aunque Whisper esté encendido: el audio queda pendiente. La próxima vez que veas la app, un aviso dice dónde quedó.
- **Si la app se cierra a mitad de la grabación** (Android la mata, o falla), lo grabado no se pierde: mientras grabas se escribe también en el almacenamiento privado de la app (1.9 MB por minuto, unos 19 MB en 10 minutos). Al volver a abrirla pasa solo a `recordings/`, con la hora del corte, y un aviso dice dónde quedó. Vale igual si se cierra mientras lo guarda. Ese archivo temporal se borra solo cuando el audio ya está entero en `recordings/`, o al descartar.
- **Con el teléfono casi lleno** (menos de 200 MB libres), la app sigue grabando pero deja de escribir el temporal, para que quepa el audio final; la pantalla de grabación lo dice. Si entonces se cierra de golpe, solo se rescata lo de antes del aviso. Si al guardar no cabe ni el audio, lo dice y lo conserva entero en memoria: libera espacio y vuelve a la app sin cerrarla, y pasa a `recordings/`.
- **Descartar** tira la grabación: no queda ningún audio. Es la única forma de que una grabación no llegue a `recordings/`.
- **Dónde**: `recordings/` **dentro de la carpeta elegida**, igual que las notas. Si elegiste la raíz del vault, es `<vault>/recordings/`; si elegiste una subcarpeta (por ejemplo `capturas/`), es `capturas/recordings/`. La app la crea si no está; si ya hay una con otras mayúsculas (`Recordings/`), usa esa.
- **Formato y nombre**: m4a (AAC, unos 240 KB por minuto), con la fecha y la hora de cuando se detuvo: `2026-11-03-091500.m4a`. Si el nombre ya existe, `-2`, `-3`, …: nunca se pisa un archivo.
- **Si el vault no responde** (se perdió el permiso de la carpeta, o la carpeta ya no está), el audio se queda en la app, se avisa, y pasa a `recordings/` la próxima vez que se abre la app con una carpeta que funcione.
- **Atajo**: mantén pulsado el ícono de la app → *Nota de voz* abre la captura grabando.

#### Transcribir en el teléfono (Whisper)

Opcional y **apagado de entrada**. Mientras grabas, toca *Transcribir en el teléfono: no* para abrir los ajustes de voz y enciende *Transcribir en el teléfono con Whisper*. Con Whisper encendido, al detener la voz pasa a texto **en el teléfono, sin red** y sin Google Play Services, con [whisper.cpp](https://github.com/ggml-org/whisper.cpp). El texto queda en el campo, donde está el cursor, con el enlace al audio debajo (`![[2026-11-03-091500.m4a]]`), para revisarlo antes de guardar; el nombre de la nota sale de la primera línea, como en cualquier captura.

- **Sin modelo**: con Whisper encendido, el micrófono pide primero el modelo (abajo). Ahí mismo se puede apagar Whisper y *Grabar* solo el audio.
- **Si falla la transcripción** (o no se oyó nada, o la cortas con *No transcribir*), el audio ya está en `recordings/` y la app lo dice. Si fue el audio lo que no se pudo guardar, también lo dice, y por qué.
- **Idioma**: español, con las palabras en inglés tal como se dicen ("revisar el pull request").
- **Cuánto tarda**: mientras transcribe se ve el tiempo que lleva y cuánto audio era; al terminar, un aviso dice cuánto tardó (*Transcrito en 0:08 (audio de 0:30)*). Si `small` tarda más que el audio, prueba `base`.
- **Si actualizas** desde una versión que ya transcribía y tenías un modelo importado, Whisper sigue encendido: nada cambia sin avisar. En una instalación nueva viene apagado.
- **No borres el enlace** al audio de la nota si quieres que cuente como transcrito: sin él, el audio vuelve a quedar pendiente.

**El modelo** se baja una vez. La app no tiene permiso de red: *Descargar* lo abre en el navegador y *Elegir archivo* lo copia a la app (nunca al vault) y comprueba su SHA-256; después puedes borrar la descarga. Un archivo incompleto o dañado se rechaza.

| Modelo | Tamaño | Español (WER en FLEURS) | Para |
|---|---|---|---|
| `small` (q5_1) | 190 MB | 5.6 % | Recomendado |
| `base` (q5_1) | 60 MB | 9.9 % | Teléfonos más lentos, o si `small` tarda demasiado |
| `large-v3-turbo` (q5_0) | 574 MB | — (large-v2: 3.0 %) | Quien no tenga prisa |

El WER es el del artículo de Whisper para el modelo sin cuantizar (tabla D.2.4); `q5` ocupa un tercio y pierde poco. También sirve cualquier otro modelo `ggml-*.bin` de whisper.cpp: se usa tal cual, sin comprobar.

### Audios pendientes

Los audios de `recordings/` que nadie transcribió quedan para un script fuera del teléfono (por ejemplo en el servidor, al que Syncthing lleva el vault). La app no trae ese script; esto es lo que tiene que saber para **no transcribir nunca dos veces**:

- **Dónde**: los `*.m4a` de cada carpeta `recordings/` del vault, sin distinguir mayúsculas en el nombre de la carpeta (una por cada carpeta que se haya elegido en la app; con la raíz, `<vault>/recordings/`). No cuentan los ocultos: Syncthing escribe `.syncthing.<nombre>.tmp` mientras copia. Tampoco los que estén dentro de una carpeta oculta (`.stversions/recordings/…`).
- **Transcrito = alguna nota lo nombra.** Un audio `2026-11-03-091500.m4a` ya está transcrito si algún `.md` del vault contiene su nombre de archivo entero, sin distinguir mayúsculas: el enlace que escribe la app (`![[2026-11-03-091500.m4a]]`), o cualquier otro (`[[…|alias]]`, `[…](recordings/…)`). "Entero" quiere decir sin letra, número, `.`, `_` ni `-` pegados delante, ni letra, número, `_` o `-` detrás: `…-091500.m4a` no cuenta como `…-091500-2.m4a`. Si ninguna nota lo nombra, está **pendiente**.
- **Lo que hace el script** con un pendiente: transcribirlo y crear una nota que lo enlace (`![[2026-11-03-091500.m4a]]`), por ejemplo con `metalmind add`. Esa nota es justo la marca de transcrito, así que la próxima pasada se lo salta. El audio no se toca ni se mueve: es la fuente de verdad, y el texto se puede regenerar.
- **Esperar un poco**: con Whisper en el teléfono, el audio llega al vault al detener y la nota que lo enlaza llega después, cuando se guarda la captura (segundos o minutos; Syncthing los puede traer en cualquier orden). Conviene procesar solo los audios sin cambios desde hace un rato (por ejemplo, `mtime` de más de 30 minutos) y volver a mirar que siga pendiente justo antes de crear la nota.
- **No buscar en carpetas ocultas** del vault: `.stversions/` (las versiones viejas de Syncthing) puede tener una nota borrada que lo nombraba, y `.git/`, `.metalmind/` tampoco son notas.

En bash (`${name//…}` no existe en `dash`), para un audio:

```bash
name=2026-11-03-091500.m4a
pattern="(^|[^[:alnum:]._-])${name//./\\.}([^[:alnum:]_-]|\$)"
(cd "$VAULT" && grep -rqiE --include='*.md' --exclude-dir='.?*' -- "$pattern" .) && echo transcrito || echo pendiente
```

La regla vive en `core` (`AudioRecordings.isTranscribed`, con tests): si cambia, cambia ahí y aquí.

**Por qué una nota que lo enlaza y no un `.md` hermano** (`recordings/2026-11-03-091500.md`): en Metalmind todo `.md` es una nota, y una sin tags es del buzón. Un `.md` por audio llenaría el buzón de notas de relleno o con el mismo texto que la nota de verdad. Además, la nota que enlaza el audio es lo que de todas formas se crea (la captura en el teléfono, `metalmind add` en el script): la marca no es un archivo aparte que se pueda desincronizar, perder o borrar sin la nota, y si alguien borra el enlace a propósito, el audio vuelve a estar pendiente, que es lo correcto porque ninguna nota guarda su texto.

### Entrar más rápido

- **Compartir con Metalmind**: desde cualquier app, *Compartir* → *Compartir con Metalmind* abre la captura con el texto o el link ya puestos. Con un link de un navegador, el título de la página va en la primera línea (y da el nombre del archivo) y la URL debajo. Al guardar, vuelves a la app de donde compartiste.
- **Tile de Ajustes rápidos**: edita los Ajustes rápidos (el lápiz del panel de notificaciones) y arrastra *Nota rápida*. Con el teléfono bloqueado, primero pide desbloquear.
- **Widget**: mantén pulsada la pantalla de inicio → *Widgets* → *Metalmind* → *Nota rápida*. Es una barra que abre la captura.
- **Nota de voz**: mantén pulsado el ícono de la app → *Nota de voz*.

## Instalar el APK

Todavía no hay versiones publicadas. Cada build de CI deja el APK debug como artefacto:

1. En la pestaña **Actions** del repo, abre la última ejecución verde de `android` en `main`.
2. Descarga el artefacto `metalmind-debug-apk` (un `.zip` con `app-debug.apk`) y descomprímelo.
3. Pásalo al teléfono y ábrelo. Android pedirá permitir instalar apps de esa fuente (el navegador o el gestor de archivos): acéptalo solo para esta instalación.

Todos los APK debug se firman con la misma clave (`app/debug.keystore`, que es pública: cualquiera podría firmar con ella un APK que se instale encima, así que instala solo los de este repo), así que uno nuevo se instala encima del anterior sin perder el modelo ni la carpeta. Los APK de CI anteriores a esa clave estaban firmados con otra: para pasar de uno de esos a uno nuevo hay que desinstalar una vez.

También por USB, con la depuración activada: `adb install app-debug.apk`.

Para compilarlo tú (JDK 17 y Android SDK con `platforms;android-35`):

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleDebug test lint   # lo mismo que corre CI
```

## Sincronizar con Syncthing

La app solo escribe en una carpeta del teléfono; Syncthing la lleva al resto de tus equipos.

1. Instala Syncthing en el teléfono (por ejemplo Syncthing-Fork, desde F-Droid) y en la computadora donde está el vault.
2. Empareja los dos dispositivos (en cada uno, **Agregar dispositivo** con el ID del otro).
3. En la computadora, comparte la carpeta del vault con el teléfono. En el teléfono, acéptala y elige dónde guardarla, por ejemplo `Documentos/vault`. Tipo de carpeta: **Enviar y recibir**.
4. En Metalmind para Android, **Elegir carpeta del vault** y elige esa misma carpeta (`Documentos/vault`) o una dentro de ella.
5. Lo que captures aparece en la computadora cuando Syncthing sincroniza. Como cada captura es un archivo nuevo, no hay conflictos aunque edites el vault en la computadora al mismo tiempo. Si editas la misma nota en dos computadoras sí puede haberlos, y la app [los marca](#inicio).

Si no quieres el vault entero en el teléfono, comparte solo una subcarpeta (por ejemplo `capturas/`) y elígela en la app; Metalmind la ve como cualquier carpeta del vault.

Con git funciona igual: elige la carpeta del clon (por ejemplo, la de Termux o la de una app de git) y haz commit y push desde ahí.

## Desarrollo

- `core/`: Kotlin puro, sin Android. Nombres de archivo, contenido y el "crear sin pisar", los tags, sus páginas y de quién cuelga cada uno (`TagPage`, `TagGraph`), cambiar un campo de una página sin tocar el resto (`TagPageEdit`), los íconos (`Tabler`, el mismo archivo que trae el escritorio), las listas de Inicio (`NoteExcerpt`, `RelativeDate`, `FolderTree`, `PinnedNotes`) y a dónde vuelve Atrás (`HomeStack`), los links (`LinkCompletion`), el formato (`Formatting`), las plantillas (`NoteTemplate`, `DateFormat`, `NoteTitle`) y sus tags (`TagsField`), crear tags y plantillas sin pisar (`NewFile`), el índice del vault (`VaultIndex`), la búsqueda (`NoteSearch`), la nota por bloques (`NoteMarkdown`, `NoteDocument`), quién la enlaza (`Backlinks`), las imágenes del vault (`VaultFiles`) y las notas de voz (`VoiceSession`, `VoiceRecorder`, `Transcript`, las grabaciones y su contrato en `AudioRecordings`, dónde está la carpeta en `ChosenFolder`, el temporal y su rescate en `LocalRecordings`, el ajuste `WhisperSetting`, la lista de modelos en `VoiceModels`). Tests JVM: `./gradlew :core:test`. Las del editor corren historias al azar; con `-Pazar=largo`, millones, en varios minutos.
- `app/`: la app, Jetpack Compose. Lee y escribe en la carpeta con el Storage Access Framework. Cuándo hay dos paneles y cómo se mueven las flechas por la lista están en `Panes`, con tests JVM: `./gradlew :app:testDebugUnitTest`.

- Editar notas que ya existen (`NoteEditor`, `NoteWriter` y `FileEditJournal` en `core`, `SafNoteFiles` en `app`). Lo usan *agregar al final* (`NoteAppender` en `core`, `Appending` en `app`) y el editor: `NoteMerge` junta, `NoteEditing` guarda y cuida el borrador, y `EditorField` es el campo, un `EditText` porque el de Compose va lento con notas largas. El porqué y el plan, en [docs/edicion.md](docs/edicion.md). `NoteWriterDeviceTest` lo prueba en el almacenamiento de verdad, con el shell reemplazando y borrando la nota en medio: necesita un dispositivo con la carpeta ya elegida en la app; sin ella, se salta.
- La papelera (`NoteTrash` en `core`, con pruebas que la cortan en cada paso; `SafTrashFiles` y `Trashing` en `app`). Qué se lista del vault, sin nada oculto, está en `VaultListing`.
- `app/src/main/cpp/`: el puente JNI con whisper.cpp. CMake baja la versión fijada (con su SHA-256) y compila ggml con una variante por cada familia de CPU ARM (dotprod, fp16, i8mm, SVE…); al arrancar se carga la mejor que tenga el teléfono. El código nativo se compila en Release (`-O3`) también en el APK debug: sin optimizar, whisper va unas 30 veces más lento (en el emulador, 199 s contra 7 s para 24 s de audio). CI lo comprueba. Whisper usa un hilo por núcleo sin contar los pequeños (`TranscribeThreads`), nunca más que los núcleos disponibles: con un hilo de más, cada paso espera al que no tiene núcleo y tarda decenas de veces más. Hace falta el NDK (`ndk;27.3.13750724`) y CMake 3.31.6 del SDK; Gradle los instala si faltan y aceptaste las licencias. Solo `arm64-v8a` (teléfonos) y `x86_64` (emulador).

- Las fórmulas las compone RaTeX (`io.github.erweixin:ratex-android`), código nativo con las fuentes de KaTeX: suma unos 5 MB al APK. Corre en su propio hilo, con pila de sobra. `FormulasDeviceTest` (en un emulador o un teléfono, `./gradlew connectedDebugAndroidTest`) comprueba que compone las mismas fórmulas que el escritorio y que ninguna rota cierra la app; CI no la corre.

- Los temas los lee `Themes` con [snakeyaml-engine](https://bitbucket.org/snakeyaml/snakeyaml-engine) (YAML 1.2, 0.3 MB sin reducir). Los dos de fábrica son copias exactas de `crates/metalmind-config/themes/` del escritorio, y de ahí salen también las claves que existen: al cambiar allá, se copian a `core/src/main/resources/themes/`, y sus snapshots a `core/src/test/resources/escritorio/`.

### Probar la transcripción en el dispositivo

CI no corre whisper (necesita un modelo de cientos de MB). En un emulador o un teléfono por USB:

```sh
D=/sdcard/Android/data/io.github.alexglezfelix.metalmind/files
adb push ggml-small-q5_1.bin $D/modelo.bin
adb push voz.wav $D/voz.wav   # 16 kHz, mono, 16 bits, con el texto de WhisperDeviceTest
./gradlew connectedDebugAndroidTest
adb logcat -s WhisperDeviceTest Whisper whisper   # el texto, el tiempo, cuántas palabras acertó y la variante de CPU
```

En logcat, `Whisper` dice cuántos hilos usa, si ggml está optimizado y qué instrucciones tiene la variante elegida (`DOTPROD`, `MATMUL_INT8` = i8mm, `SVE`…); `whisper` dice de qué archivo la cargó (`load_backend: loaded CPU backend from …/libggml-cpu-android_armv8.6_1.so`). Para comparar hilos: `./gradlew connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.threads=6`.

Sin esos archivos, `WhisperDeviceTest` se salta. `VoiceRecordingsDeviceTest` comprueba el m4a y, si la app ya tiene carpeta elegida, que el audio llegue a `recordings/` sin pisar otro, que, sin carpeta, espere en la app y pase después, y que se rescate lo que dejó una grabación cortada. El micrófono del emulador no recibe audio del anfitrión con PipeWire, por eso la prueba usa un WAV en lugar del micrófono; lo demás (VoiceSession, JNI, whisper) es lo mismo que en la app.

Licencia: GPL-3.0. whisper.cpp y ggml son MIT; los modelos de Whisper, MIT (OpenAI). RaTeX es MIT, y las fuentes de KaTeX que trae, SIL OFL 1.1. snakeyaml-engine es Apache-2.0. Los íconos de los tags son de Tabler Icons, MIT; su licencia va en la app (`tabler.LICENSE`).
