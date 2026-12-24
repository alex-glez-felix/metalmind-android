# Editar en el teléfono

**Cambio de rumbo, 24-dic-2026.** Este documento empezó con la [issue #19](https://github.com/alex-glez-felix/metalmind-android/issues/19): el teléfono captura y encuentra, y editar es "corregir algo o agregar una línea". Ya no: es donde Alex tiene más tiempo para usar Metalmind, y decidió tener ahí un **editor de la nota completa**.

**Qué se hace:** agregar al final, el editor completo y marcar casillas, en ese orden y detrás de un ajuste apagado. Se escribe siempre con la receta de §2. El diseño del editor está en §8, aprobado y sin implementar.

**El precio:** hoy no hay conflictos porque la app solo crea archivos. Syncthing los detecta **por archivo**, no por renglón: si la misma nota cambia en el teléfono y en la computadora antes de sincronizar, habrá una copia `.sync-conflict-`, aunque en el teléfono solo se haya agregado una línea. Ningún cuidado al escribir lo evita; solo se puede hacer raro y visible.

## 1. Qué ediciones valen la pena

De menor a mayor riesgo:

| Edición | Qué puede salir mal | ¿Vale la pena? |
| --- | --- | --- |
| Marcar una casilla | Cambia un byte (`[ ]` → `[x]`), así que no puede quedar a medias. El riesgo es marcar otra si la nota cambió | Sí |
| Agregar al final | No toca lo que ya estaba y no depende de lo que se veía en pantalla | Sí, la primera: es la más útil |
| Corregir un renglón | Reescribe desde ese renglón hasta el final. Si el renglón ya no dice lo mismo, hay que parar | Lo hace el editor |
| Cambiar tags | En el texto es corregir un renglón. En `tags:` hay que reescribir YAML ajeno sin cambiarle el formato | Con el editor, y aparte la hoja para personalizar un tag |
| Editar todo el texto | Entre abrir y guardar pasan minutos: guardar tal cual pisaría lo que haya llegado mientras tanto | Sí, guardando solo los renglones cambiados (§8) |

Tampoco: renombrar, mover, borrar ni fusionar. Cambian links en otras notas y son trabajo del escritorio.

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

**Se eligió C**, después de haber empezado por B: con el teléfono como lugar principal, corregir de a un renglón se queda corto. Lo hecho para B sirve igual: la escritura, la anotación y la recuperación no cambian.

## 6. Plan

Cada PR se puede fusionar sola. La app no modifica ninguna nota hasta la 4. Las tres primeras están hechas.

| PR | Contenido | Hecho cuando |
| --- | --- | --- |
| **1. `core`: aplicar una edición** | Función pura: bytes y edición → bytes nuevos, o "ya no coincide" | Tests JVM: BOM, `\r\n`, sin salto final, acentos en NFD, UTF-8 inválido, renglón repetido y archivo vacío. Fuera de lo editado, los bytes son idénticos |
| **2. Escribir con la receta** | Escritura SAF, anotación y recuperación, sin conectar a la app. Sin interfaz | Tests JVM que cortan en cada paso: la nota queda como antes, como después o recuperable. En emulador: reemplazar con rename a media escritura no pierde lo remoto y se detecta; una nota borrada no reaparece vacía |
| **3. Avisar de las copias** | Las `.sync-conflict-` llevan una marca en las listas, y la nota original enlaza a su copia. Solo lectura | Tests del nombre (con puntos, en subcarpeta, original ausente). No borra ni mezcla nada |
| **4. Agregar al final** | Botón en la nota, ajuste *Permitir modificar notas* (apagado), recuperación al abrir la app y README al día | Funciona aunque la nota cambie mientras se escribe. Lo escrito sobrevive a matar la app. Avisa si la nota termina en un bloque de código sin cerrar. Con el ajuste apagado, los archivos quedan idénticos |
| **5. `core`: juntar renglones** | Diferencia por renglones, mezcla de tres vías y paso entre bytes y texto (§8). Sin interfaz | Tests al azar: si solo cambia un lado, sale ese lado; lo que cada quien escribió está en el resultado o en un choque; los renglones no tocados son idénticos en bytes. Los casos de §8, comparados con `git merge-file` |
| **6. `core`: borrador y guardado** | El borrador en la app, y `NoteWriter` guardando una mezcla | Cortado en cualquier paso, la nota queda como antes, como después o recuperable, y lo escrito nunca falta. Si la nota cambia entre leer y escribir, se mezcla otra vez |
| **7. El editor** | La pantalla: campo, guardar al salir, borrador, lápiz en la nota | Emulador con teclado: escribir, salir, volver, girar y matar la app. Con el ajuste apagado no hay lápiz. Menos de 16 ms por tecla con 250 000 caracteres en el emulador |
| **8. Cuando chocan** | La pantalla que muestra las dos versiones | Ninguna de las dos se pierde aunque se mate la app a la mitad. Hasta decidir, el archivo queda como llegó |
| **9. Comodidad** | Barra de formato, listas, sugerencias de `#` y `[[`, deshacer, y entrar por donde se leía | Las mismas pruebas de teclado que la captura. Entrar y salir no mueve la lectura |
| **10. Marcar casillas** | `☐`/`☑` tocables al leer | Cambia un solo byte. Listas anidadas, citas, casillas iguales y dentro de código. Si la nota cambió, no marca y recarga |

La 7 y la 8 salen juntas en un APK: sin la 8, un choque dejaría lo escrito en borrador sin manera de resolverlo.

El orden con lo demás: ver color e ícono de los tags → PR 4 → nota del día → editor (5 a 9) → personalizar tags → casillas (10).

**La PR 4 no cambia.** Conviene hacerla antes que el editor por tres razones: estrena el ajuste y la recuperación con la edición de menor riesgo; la nota del día la necesita; y sigue sirviendo después (§8, *Atajos*). La antigua PR 6, corregir un renglón, desaparece.

## 7. Decisiones

De Alex, 24-dic-2026:

1. **La app puede modificar una nota, pero solo cuando él lo pide.** El ajuste *Permitir modificar notas* empieza apagado. Reemplaza a "nunca modifica una nota" desde la PR 4; hasta entonces la garantía sigue igual.
2. **Editor de la nota completa en el teléfono.** Reemplaza a "un renglón a la vez", decidido unas horas antes.
3. **Lo que se agrega va tal cual**, sin fecha ni hora.

Al implementar las PRs 1 y 2:

4. **Marcar una casilla exige que toda la nota siga igual**, no solo ese renglón. Con dos casillas idénticas y renglones nuevos arriba, el mismo número puede ser la otra. *Agregar al final* no lo exige, y el editor mezcla.
5. **La recuperación se conecta en la PR 4**, no al abrir la app desde la 2. Puede escribir en una nota, y lo que responde (repetir, olvidar, "la nota cambió") necesita pantalla.

**Requisito antes de usarlo con el vault bueno:** el versionado de Syncthing activado en la computadora y en el teléfono. Si no se usa git, es la única red que no depende de Metalmind. En el vault de pruebas se puede probar sin él. Va dicho junto al ajuste y en el README.

## 8. El editor completo

### Guardar es juntar

Al abrir se guarda la **base**: los bytes de la nota en ese momento. Al guardar no se escribe el texto del campo encima del archivo:

1. Se comparan por renglones la base y lo escrito. Eso da los cambios de Alex.
2. Se lee la nota otra vez y se ponen esos cambios en **lo que haya ahora**.
3. Se escribe con la receta de §2, que ya comprueba, anota y relee. Si cambió justo entonces, se vuelve al paso 2.

Si nadie más tocó la nota, el resultado es lo escrito. Si llegó algo mientras tanto, es una mezcla de tres vías. Es el mismo camino en los dos casos.

**Se junta solo cuando los cambios no se tocan:** tiene que quedar al menos un renglón sin cambios entre unos y otros. Es la regla de `git merge-file` ([documentación][git-merge-file]), que probé con estos casos:

| Caso | `git merge-file` | Aquí |
| --- | --- | --- |
| Un renglón intacto en medio | Junta | Junta |
| Renglones pegados | Choca | Choca |
| El mismo cambio en los dos lados | Una vez | Una vez |
| Los dos agregan al final | Choca | **Junta**: lo del teléfono va después. Es *agregar al final*, que vale en cualquier versión |
| Los dos ponen `tags:` en sitios distintos del frontmatter | Junta, y **quedan dos `tags:`** | **Choca**: si los dos tocaron el frontmatter, no se junta |

Tras juntar, un aviso lo dice: *Se juntó con lo que cambió en otro equipo*. Descarto la mezcla por aproximación, como `diff-match-patch` en Obsidian Sync: aplica cambios [aunque el texto no coincida][dmp], y Obsidian avisa que puede [duplicar texto][ob-sync].

### Cuando chocan

No se escribe nada. El archivo queda como llegó, lo de Alex sigue en el borrador y la nota lo dice. La pantalla enseña **solo las zonas que chocan**, porque lo demás ya está junto:

> **2 lugares chocan**
> *Aquí:* Reunión el martes a las 10
> *En otro equipo:* Reunión el miércoles
> ( ) La de aquí  ( ) La del otro equipo  (•) Las dos

- **Las dos** viene elegida: es la que no pierde nada, y se arregla después en el editor.
- *Dejarlo para después* conserva el borrador.
- *Guardar lo mío como nota aparte* crea un archivo nuevo y deja la nota como llegó.

### Cuándo se guarda

**Al salir de la nota o de la app, y con un botón ✓.** No cada segundo.

Syncthing crea una copia en conflicto cuando los dos equipos cambiaron el archivo sin haber visto lo del otro. Importa eso, no cuántas veces se guardó: cada guardado solo sube el contador [de ese equipo][st-vector].

| Cuándo | Si llega un cambio de la computadora mientras se edita |
| --- | --- |
| Cada segundo | El archivo del teléfono ya cambió: copia en conflicto, que Syncthing no sabe juntar |
| **Al salir** | El archivo sigue intacto, el cambio entra limpio y **lo junta la app** |
| Solo con botón | Igual, pero es fácil olvidarlo y que la computadora siga con lo viejo |

Queda el riesgo de siempre: editar en los dos sin que hayan sincronizado. Eso lo resuelve la marca de *copia en conflicto*, no el editor.

"Salir de la app" es `onStop`, el sitio que Android recomienda [para guardar][lifecycle]. Si la app muere ahí, están el borrador y la anotación. Un choque al salir no abre nada: queda en borrador y se avisa al volver.

### El borrador

- Vive en la app: la base, el texto y el cursor. Se escribe un segundo después de la última tecla y al pausar.
- **No va en el estado de la pantalla.** Android lo pasa por un búfer de [1 MB para toda la app][ttl], y una nota larga la cerraría. `EditText` guarda ahí su texto [por su cuenta][et-freeze]: hay que apagárselo.
- Una nota con borrador lleva la marca *Sin guardar* en las listas, y abrirla vuelve al editor donde se estaba.
- Se borra solo cuando el guardado se comprobó, o con *Descartar*, que pregunta.
- Si borraron la nota, ofrece guardar lo escrito como nota nueva. No la revive sola.

### Qué bytes cambian

- Los renglones no tocados se copian **de los bytes del archivo**, cada uno con su salto. Así quedan igual el BOM, los `\r\n` (también mezclados con `\n`) y los acentos en NFD.
- Un renglón nuevo lleva el salto de su vecino.
- Antes de dejar editar se comprueba la ida y vuelta: bytes a texto y de regreso, sin cambios, tiene que dar lo mismo. Si no da, la nota es solo de lectura y lo dice. Lo mismo si no es UTF-8 o pasa de 4 MB.

### Notas largas: el campo de texto

Medí cuánto trabaja la app por cada tecla de Gboard con el cursor a media nota (30 teclas, compilación de pruebas, emulador con Android 14). Es el percentil 90: cuando va atrasado, Compose junta varias teclas en un cuadro y la mediana engaña.

| Caracteres | `BasicTextField` (valor) | `BasicTextField` (estado) | `EditText` |
| --- | --- | --- | --- |
| 5 000 | 235 ms | 179 ms | **11 ms** |
| 50 000 | 466 ms | 571 ms | **9 ms** |
| 250 000 | 1.7 s | 1.7 s | **13 ms** |
| 1 000 000 | 4.5 s | 4.5 s | **12 ms** |

Un cuadro dura 16 ms. **No lo medí en el S24**, que debería ser más rápido, pero la diferencia es de forma: Compose empeora con el largo de la nota y `EditText` no. `EditText` lo medí suelto.

**Dentro de una pantalla de Compose se mantiene**, medido igual con un prototipo: barra de arriba, barra de formato, y sugerencias sobre un vault de 2000 notas. Son 60 acciones por casilla, percentil 90:

| Caracteres | Escribir | En un `#tag` | En un `[[link` | Listas | Barra de formato | Extender la selección |
| --- | --- | --- | --- | --- | --- | --- |
| 5 000 | 11 a 14 ms | 8 ms | 14 ms | 8 ms | 22 ms | 7 ms |
| 50 000 | 12 a 15 ms | 8 ms | 13 ms | 10 ms | 26 ms | 14 ms |
| 250 000 | 12 a 13 ms | 9 ms | 9 ms | 9 ms | 24 ms | 7 ms |

La primera versión daba de 23 a 57 ms con 5 000 y 50 000, por dos cosas que hay que cuidar: con «ajustarse al contenido», el campo volvía a medir la nota y la pantalla en cada tecla, así que lleva un tamaño fijo; y las sugerencias se buscan fuera del hilo principal. Queda una pausa de 130 a 160 ms la primera vez que salen las sugerencias de tags.

**Propongo `EditText` dentro de la pantalla de Compose.** Trae además [deshacer y rehacer][tv-undo]; el de `BasicTextField` es experimental en nuestra versión. El precio es adaptar la barra, las listas y las sugerencias, que hoy hablan con el campo de Compose. Sus reglas están en `core` y no cambian, pero tienen que mirar solo el renglón del cursor y no copiar la nota en cada tecla.

La nota más larga tarda en **abrirse**: 2.6 s con un millón de caracteres, contra 0.7 s con cinco mil. Se ve un indicador mientras tanto.

### Comodidad

- **Entrar por donde se leía:** un lápiz abre el editor con el cursor en el primer renglón visible, y al salir la lectura vuelve al renglón del cursor. Los bloques de la vista de lectura hoy no saben de qué renglón salen: hay que agregarlo al parser.
- **Enter, listas, barra de formato, `#` y `[[`** funcionan como en la captura.
- **Deshacer y rehacer** con botones y con `Ctrl+Z`. El historial dura mientras la nota esté abierta, y se vacía si se juntó con un cambio de fuera.
- Se edita el markdown tal cual, con el frontmatter a la vista.

### Atajos: siguen aparte

- **Agregar al final** no necesita base y nunca choca. Es lo más rápido para la nota del día, y es la PR 4.
- **Marcar casillas** es un toque mientras se lee; con el editor serían cuatro pasos. Va después, porque necesita lo mismo que *entrar por donde se leía*: saber de qué renglón sale cada cosa.

### Decisiones

Las tomó Ciel el 24-dic-2026 como valores iniciales. **Falta verificarlas con Alex** cuando lo pruebe; se pueden cambiar.

1. **Se guarda solo al salir** de la nota o de la app, con ✓ para guardar sin salir.
2. **Junta sin preguntar** si los cambios no se tocan, y avisa. Antes de juntar, la app guarda la nota como estaba, para poder **deshacer esa mezcla** desde el aviso.
3. **El markdown queda a la vista**, para empezar.

Condiciones para hacerlo:

- **`EditText` solo si la medición se mantiene** dentro de una pantalla de Compose, con `#` y `[[`, la barra de formato y la selección. Medido y cumplido el 24-dic-2026: ver *Notas largas*.
- **La mezcla se prueba con notas y cambios al azar**: ningún renglón de ninguno de los dos lados se pierde, y lo no tocado queda byte a byte.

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
[git-merge-file]: https://git-scm.com/docs/git-merge-file
[dmp]: https://github.com/google/diff-match-patch#readme
[st-vector]: https://github.com/syncthing/syncthing/blob/3875bc41607eb4843d7d95deb607ac5fe5d6efde/lib/protocol/vector.go#L122-L141
[lifecycle]: https://developer.android.com/guide/components/activities/activity-lifecycle#onstop
[ttl]: https://developer.android.com/reference/android/os/TransactionTooLargeException
[et-freeze]: https://github.com/aosp-mirror/platform_frameworks_base/blob/6e47c7075b91983ae501114425ea25e6df7690c8/core/java/android/widget/EditText.java#L118-L121
[tv-undo]: https://github.com/aosp-mirror/platform_frameworks_base/blob/6e47c7075b91983ae501114425ea25e6df7690c8/core/java/android/widget/TextView.java#L14531-L14541
