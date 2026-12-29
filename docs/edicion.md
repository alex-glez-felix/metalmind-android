# Edición mínima en el teléfono

Aprobado el 24-dic-2026 (§7); se implementa por partes (§6). Parte de la [issue #19](https://github.com/alex-glez-felix/metalmind-android/issues/19): el teléfono captura y encuentra; editar es "corregir algo o agregar una línea".

**Qué se hace:** permitir tres ediciones y ninguna más: agregar al final, marcar una casilla y corregir un renglón. En ese orden, detrás de un ajuste apagado, y sin editor de texto completo.

**El precio:** hoy no hay conflictos porque la app solo crea archivos. Syncthing los detecta **por archivo**, no por renglón: si la misma nota cambia en el teléfono y en la computadora antes de sincronizar, habrá una copia `.sync-conflict-`, aunque en el teléfono solo se haya agregado una línea. Ningún cuidado al escribir lo evita; solo se puede hacer raro y visible.

## 1. Qué ediciones valen la pena

De menor a mayor riesgo:

| Edición | Qué puede salir mal | ¿Vale la pena? |
| --- | --- | --- |
| Marcar una casilla | Cambia un byte (`[ ]` → `[x]`), así que no puede quedar a medias. El riesgo es marcar otra si la nota cambió | Sí |
| Agregar al final | No toca lo que ya estaba y no depende de lo que se veía en pantalla | Sí, la primera: es la más útil |
| Corregir un renglón | Reescribe desde ese renglón hasta el final. Si el renglón ya no dice lo mismo, hay que parar | Sí, la última |
| Cambiar tags | En el texto es corregir un renglón. En `tags:` hay que reescribir YAML ajeno sin cambiarle el formato | Sin función propia: se agrega `#tag` al final o se corrige el renglón |
| Editar todo el texto | Entre abrir y guardar pasan minutos, y al guardar se escribe la nota entera, con lo viejo incluido | No |

Tampoco: renombrar, mover ni fusionar. Cambian links en otras notas y son trabajo del escritorio. Borrar tampoco estaba; desde el 29-dic-2026 una nota se puede mandar a la [papelera](#9-la-papelera), que no la borra.

## 2. Escribir seguro por SAF

### Lo que Android da y lo que no

- **No se puede reemplazar un archivo con un rename.** `renameDocument` del almacenamiento del teléfono busca un nombre libre antes de renombrar: el resultado sería `nota (1).md` ([código][fsp-rename], [nombre único][fu-unique]; igual en las ramas de Android 10, 14, 15 y 16). El [proveedor de Termux][termux] ni siquiera implementa renombrar. Borrar y renombrar deja un rato sin nota.
- **`"w"` puede truncar o no**, según el proveedor ([documentación][cr-w]). `"wt"` vacía el archivo al abrirlo ([modos][pfd-mode]): si la app muere ahí, la nota queda vacía.
- **`"rw"` no vacía**, y según la documentación implica [un archivo normal en disco][dp-rw] en el que se puede mover la posición. En el código, ese modo [crea el archivo][fu-mode] si no existe, pero en el almacenamiento del teléfono no llega a hacerlo: con la URI de la carpeta elegida, consultar, leer o abrir una nota borrada da `IllegalArgumentException`. Otro proveedor podría crearla vacía, así que se comprueba antes de abrir.
- No encontré en SAF un candado ni un "escribe solo si no cambió". Siempre queda una ventana, aunque sea de milisegundos.

### La receta

1. **Leer los bytes del archivo en ese momento, nunca los del índice.** El índice guarda el texto en NFC, cambia los bytes inválidos por `�` y deja vacías las notas de más de 4 MB: guardar desde ahí dañaría la nota. Se conservan el BOM, los `\r\n` y los acentos como estén. Si no es UTF-8 válido o pasa de 4 MB, no se edita.
2. **Anotar la edición en la app** (`filesDir`, con `fsync`): qué nota, el contenido de antes y el de después.
3. **Abrir una sola vez con `"rw"`**, releer por ese mismo descriptor y comparar con el paso 1. Si difiere, parar.
4. **Escribir solo desde donde cambia**, recortar al largo nuevo, `fsync` y cerrar.
5. **Reabrir por su URI y comparar.** Si está bien, se borra la anotación. Si no, se avisa y el texto escrito sigue en la app.

### Qué pasa si…

| Situación | Resultado con la receta |
| --- | --- |
| **La app muere a la mitad** | Al volver a abrir, la anotación dice qué hacer. Si la nota está como antes, se ofrece repetir; si está como después, se borra la anotación; si es una mezcla de las dos, se completa; si es otra cosa, no se toca y se pregunta |
| **…y Syncthing pasa antes de que se arregle** | Se propaga la nota a medias. Syncthing descarta un archivo que [cambia mientras lo lee][st-hash], pero no puede saber que uno quieto está incompleto. Junta cambios [unos 10 s][st-scan], así que pasa si no se vuelve a abrir la app enseguida |
| **La nota cambió entre leer y guardar** | Agregar usa siempre lo recién leído. Casilla y renglón paran, muestran la nota nueva y conservan lo escrito |
| **Syncthing la reemplaza justo durante el guardado** | Syncthing escribe un temporal y [lo renombra encima][st-finish]. Nuestro descriptor sigue en el archivo viejo: se pierde *nuestra* edición, no la remota, y el paso 5 lo detecta. Con "comprobar y luego abrir con `"wt"`" sería al revés: se pisaría la remota sin aviso ni copia |
| **Guardamos justo antes que Syncthing** | Antes de reemplazar compara el archivo con su base de datos; si no coincide, [no lo toca y lo vuelve a escanear][st-changed]. Después lo trata como conflicto |
| **Las dos copias cambiaron sin conexión** | Conserva el nombre la de [fecha de modificación más reciente][st-wins]; la otra pasa a [`nota.sync-conflict-…md`][st-conflict], que se sincroniza como una nota más |
| **git** | `git pull` y `git merge` [se detienen][git-merge] si van a tocar un archivo con cambios sin commit. Al actualizar, git [borra y crea el archivo][git-entry]: mismo caso que Syncthing. Un merge con conflicto deja marcas `<<<<<<<` en la nota |

**Comprobado en emuladores con Android 10, 14 y 16** (24-dic-2026), en el almacenamiento compartido y con el shell haciendo de Syncthing: reemplazar la nota con un rename en cinco puntos de la escritura no pierde lo remoto y se detecta; `renameDocument` no reemplaza; una nota borrada no reaparece; y si la app muere a media escritura, la nota se completa al recuperar. No se probó con Syncthing de verdad, en un teléfono, ni con el proveedor de Termux.

La red de seguridad de Syncthing es su [versionado][st-ver]: viene apagado, se activa por equipo y guarda la versión anterior solo de lo que llega **de otros** equipos.

## 3. Qué ve el escritorio

Revisado en `metalmind` `9feb613`, leyendo el código. `metalmind-vault` vigila cada carpeta con inotify, junta eventos durante 100 ms y relee del disco. `metalmind-buffer` no sabe de archivos: quien compara es `Document`, en `metalmind-ui`, con un hash de lo último que leyó o escribió.

| La nota en el escritorio | Qué pasa cuando llega el cambio del teléfono |
| --- | --- |
| Abierta, sin cambios | [Se relee sola][mm-refresh]; las marks siguen en su línea |
| Abierta, con cambios sin guardar | [No se pisa][mm-changed]. Sale el aviso `W12` y la barra dice "cambió en disco: :w! o :e!". El [autoguardado se detiene][mm-autosave] para esa nota. `:w!` deja lo del escritorio y `:e!` lo del teléfono; todavía no hay diff ni mezcla |
| Ya guardada, pero sin sincronizar | Metalmind no avisa. Syncthing crea la copia en conflicto, y en la lista sale como otra nota |

El autoguardado viene encendido y espera 1 s, así que el segundo caso es raro y **el tercero es el normal**. Con `:w!` la versión del teléfono se puede recuperar del historial, que registra los cambios externos con el vault abierto. Con `:e!` se pierde lo que no se había guardado.

El escritorio ya edita otros archivos con un modelo que sirve aquí: [`TextEdit`][mm-edit] lleva el rango, el texto viejo y el nuevo, y si el viejo ya no está ahí no aplica nada.

## 4. Qué hacen otras apps

| App | Ante un conflicto |
| --- | --- |
| **Obsidian** | [Relee los cambios externos][ob-store]. Con Obsidian Sync, [mezcla el markdown][ob-sync] y avisa que puede duplicar texto; desde la 1.9.7 se puede pedir una copia en conflicto. Con Syncthing esa mezcla no interviene |
| **Markor** | Relee al volver a la app si cambió la fecha del archivo. [Al guardar][markor-save] no comprueba si cambió por fuera: gana el último, sin aviso. Confirma que el tamaño escrito alcance, y evita guardar notas casi vacías |
| **Joplin** | Lo remoto reemplaza a lo local, y lo local va a un [cuaderno de conflictos][joplin] |
| **Orgzly Revived** | [Marca el cuaderno][orgzly] como modificado en los dos lados, en vez de elegir por su cuenta |

Conclusión: no mezclar automáticamente, no pisar en silencio como Markor, y enseñar el conflicto donde se ve la nota.

## 5. Opciones

| | A. Nota nueva enlazada | B. Ediciones por renglón | C. Editor completo |
| --- | --- | --- | --- |
| Qué es | "Agregar" crea otra nota con `[[la original]]` | Agregar, casilla y corregir un renglón | Abrir la nota como texto y guardar |
| Conflictos | Ninguno | Solo si la misma nota cambió en los dos lados | Los de B, más los de tener texto viejo abierto varios minutos |
| Daño posible | Ninguno | Acotado y recuperable | La nota entera |
| Cumple la #19 | A medias: no corrige y llena el buzón | Sí | De más: es el editor que la #19 descarta |
| Trabajo | Poco | Medio | Mucho: cursor, deshacer, borradores y pantalla de conflicto |

**Se eligió B.** A no resuelve la errata, que es la razón para editar. C agrega riesgo para algo que se hace mejor en la computadora. La forma de escribir de B serviría igual si algún día se quiere C.

## 6. Plan

Cada PR se puede fusionar sola. La app no modifica ninguna nota hasta la 4.

| PR | Contenido | Hecho cuando |
| --- | --- | --- |
| **1. `core`: aplicar una edición** | Función pura: bytes y edición → bytes nuevos, o "ya no coincide" | Tests JVM: BOM, `\r\n`, sin salto final, acentos en NFD, UTF-8 inválido, renglón repetido y archivo vacío. Fuera de lo editado, los bytes son idénticos |
| **2. Escribir con la receta** | Escritura SAF, anotación y recuperación, sin conectar a la app. Sin interfaz | Tests JVM que cortan en cada paso: la nota queda como antes, como después o recuperable. En emulador: reemplazar con rename a media escritura no pierde lo remoto y se detecta; una nota borrada no reaparece vacía |
| **3. Avisar de las copias** | Las `.sync-conflict-` llevan una marca en las listas, y la nota original enlaza a su copia. Solo lectura | Tests del nombre (con puntos, en subcarpeta, original ausente). No borra ni mezcla nada |
| **4. Agregar al final** | Botón en la nota, ajuste *Permitir modificar notas* (apagado), recuperación al abrir la app y README al día | Funciona aunque la nota cambie mientras se escribe. Lo escrito sobrevive a matar la app. Avisa si la nota termina en un bloque de código sin cerrar. Con el ajuste apagado, los archivos quedan idénticos |
| **5. Marcar casillas** | `☐`/`☑` tocables. `NoteMarkdown` tiene que decir de qué byte sale cada una; hoy no lo guarda | Cambia un solo byte. Tests con listas anidadas, citas, casillas iguales y dentro de código. Si la nota cambió, no marca y recarga |
| **6. Corregir un renglón** | Pulsación larga → *Corregir renglón*, con el markdown a la vista | Si el renglón cambió, no guarda, muestra el actual y conserva lo escrito, que se puede copiar o guardar como nota nueva |

Entre la 4 y la 5 conviene usarla unos días en el S24 con Syncthing real y contar las copias en conflicto. Si salen seguido, se para ahí.

## 7. Decisiones

De Alex, 24-dic-2026:

1. **La app puede modificar una nota, pero solo cuando él lo pide.** El ajuste *Permitir modificar notas* empieza apagado. Reemplaza a "nunca modifica una nota" desde la PR 4; hasta entonces la garantía sigue igual.
2. **Un renglón a la vez.** Sin editor de texto completo.
3. **Lo que se agrega va tal cual**, sin fecha ni hora.

Al implementar las PRs 1 y 2:

4. **Corregir un renglón o marcar una casilla exige que toda la nota siga igual**, no solo ese renglón. Con dos casillas idénticas y renglones nuevos arriba, el mismo número puede ser la otra. *Agregar al final* no lo exige.
5. **La recuperación se conecta en la PR 4**, no al abrir la app desde la 2. Puede escribir en una nota, y lo que responde (repetir, olvidar, "la nota cambió") necesita pantalla.

**Pendiente antes de la PR 4:** el versionado de Syncthing. No se sabe cómo está configurado en la computadora ni en el teléfono. La recomendación es activarlo en los dos: si no se usa git, es la única red que no depende de Metalmind.

## 9. La papelera

Aprobada por Alex el 29-dic-2026. *Mandar a la papelera* mueve la nota a `.trash/`, en la raíz de la carpeta elegida, con la regla de `trash_file` en el escritorio: va suelta, sin sus carpetas, y si el nombre está ocupado, `nota 1.md`, `nota 2.md`… Aquí los nombres se comparan sin distinguir mayúsculas, como el almacenamiento de Android. Necesita *Permitir modificar notas*.

**La nota está entera en algún sitio en todo momento** (`NoteTrash` en `core`, `SafTrashFiles` en `app`):

1. Al preguntar se lee la nota. Al confirmar se vuelve a leer: si cambió, no se manda y se dice.
2. Se mueve con `moveDocument`, que en el almacenamiento del teléfono es un rename: antes está en su sitio y después en la papelera, sin nada en medio.
3. Se comprueba lo que llegó. Si cambió justo antes de moverla, vuelve a su sitio.
4. `moveDocument` no deja elegir el nombre. Si está ocupado, la nota pasa primero a una carpeta nueva dentro de `.trash/` (`moviendo/`), ahí se renombra y de ahí sale. *Deshacer* hace lo mismo al revés, así que en su sitio tampoco se ve a medias.
5. Si mover falla, no se manda. Solo si el proveedor dice que no sabe mover: copiar, bajar la copia a disco, leerla, comprobar que el original siga igual y solo entonces borrarlo.

| Si… | Queda |
| --- | --- |
| la app muere al mover | La nota en su sitio o en la papelera, nunca repetida. Con el nombre ocupado puede quedar en `.trash/moviendo/` |
| la app muere al copiar | Una copia de más, quizá a medias. El original no se borra hasta comprobarla |
| llega otra versión de otro equipo | Al mover, o se queda en el vault o va a la papelera: no se pierde ninguna. Al copiar queda un instante entre la última lectura y el borrado |
| al deshacer ya hay otra nota en su sitio | No se toca, y la de la papelera sigue ahí |

**Lo que esté sin guardar.** Si la nota tiene un borrador del editor o algo por agregarle, no se manda: se avisa y se ofrece abrirla. Mandarla con lo último que decía el archivo perdería de vista lo escrito, y guardarlo antes sería cambiar la nota sin que se pidiera. Lo que se empezó en la captura para la nota de hoy no la detiene: vive aparte, sigue en *Nota de hoy* y crea la nota otra vez al guardarlo.

**Las fijadas** no se tocan: van por ruta, así que la nota deja de verse y, al deshacer, vuelve fijada donde estaba.

**Syncthing.** Con `.trash` en `.stignore`, los demás equipos solo ven que la nota se borró; la papelera es de cada equipo. Si no está ignorada, se sincroniza como una carpeta más.

Sin hacer: ver o vaciar la papelera, borrar carpetas y elegir varias notas.

[fsp-rename]: https://github.com/aosp-mirror/platform_frameworks_base/blob/6e47c7075b91983ae501114425ea25e6df7690c8/core/java/com/android/internal/content/FileSystemProvider.java#L281-L308
[fu-unique]: https://github.com/aosp-mirror/platform_frameworks_base/blob/6e47c7075b91983ae501114425ea25e6df7690c8/core/java/android/os/FileUtils.java#L1107-L1121
[fu-mode]: https://github.com/aosp-mirror/platform_frameworks_base/blob/6e47c7075b91983ae501114425ea25e6df7690c8/core/java/android/os/FileUtils.java#L1433-L1464
[termux]: https://github.com/termux/termux-app/blob/e61a5bec9cb0a4b69476c35d08381a3ab94c6c4d/app/src/main/java/com/termux/filepicker/TermuxDocumentsProvider.java
[cr-w]: https://developer.android.com/reference/android/content/ContentResolver#openOutputStream(android.net.Uri,%20java.lang.String)
[pfd-mode]: https://developer.android.com/reference/android/os/ParcelFileDescriptor#parseMode(java.lang.String)
[dp-rw]: https://developer.android.com/reference/android/provider/DocumentsProvider#openDocument(java.lang.String,%20java.lang.String,%20android.os.CancellationSignal)
[st-hash]: https://github.com/syncthing/syncthing/blob/3875bc41607eb4843d7d95deb607ac5fe5d6efde/lib/scanner/blockqueue.go
[st-scan]: https://docs.syncthing.net/users/syncing.html#scanning
[st-finish]: https://github.com/syncthing/syncthing/blob/3875bc41607eb4843d7d95deb607ac5fe5d6efde/lib/model/folder_sendrecv.go#L1717-L1769
[st-changed]: https://github.com/syncthing/syncthing/blob/3875bc41607eb4843d7d95deb607ac5fe5d6efde/lib/model/folder_sendrecv.go#L2157-L2192
[st-wins]: https://github.com/syncthing/syncthing/blob/3875bc41607eb4843d7d95deb607ac5fe5d6efde/lib/protocol/bep_fileinfo.go#L210-L229
[st-conflict]: https://docs.syncthing.net/users/syncing.html#conflicting-changes
[st-ver]: https://docs.syncthing.net/users/versioning.html
[git-merge]: https://git-scm.com/docs/git-merge#_pre_merge_checks
[git-entry]: https://github.com/git/git/blob/dec13ab65fd1479d0d70a320aeac692fd289dcf2/entry.c
[mm-refresh]: https://github.com/alex-glez-felix/metalmind/blob/9feb61371e8e75d7cf88874864fb6325c3d02536/crates/metalmind-ui/src/workspace/show.rs#L135-L167
[mm-changed]: https://github.com/alex-glez-felix/metalmind/blob/9feb61371e8e75d7cf88874864fb6325c3d02536/crates/metalmind-ui/src/workspace/jumps.rs#L110-L140
[mm-autosave]: https://github.com/alex-glez-felix/metalmind/blob/9feb61371e8e75d7cf88874864fb6325c3d02536/crates/metalmind-ui/src/workspace/autosave.rs#L147-L171
[mm-edit]: https://github.com/alex-glez-felix/metalmind/blob/9feb61371e8e75d7cf88874864fb6325c3d02536/crates/metalmind-vault/src/edit.rs
[ob-store]: https://obsidian.md/help/data-storage
[ob-sync]: https://github.com/obsidianmd/obsidian-help/blob/1264c89a48d3d1c1b1cb293fdae6b803eae1cd1e/en/Obsidian%20Sync/Troubleshoot%20Obsidian%20Sync.md#conflict-resolution
[markor-save]: https://github.com/gsantner/markor/blob/9924028b89da346bfff4bb8b4df140cf9c2c5813/app/src/main/java/net/gsantner/markor/model/Document.java#L286-L364
[joplin]: https://joplinapp.org/help/apps/conflict/
[orgzly]: https://github.com/orgzly-revived/orgzly-android-revived/blob/594855326c278d4e85aa557416a2f1eb497bc6bb/app/src/main/java/com/orgzly/android/sync/BookSyncStatus.kt#L19-L22
