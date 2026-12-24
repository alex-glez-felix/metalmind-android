package io.github.alexglezfelix.metalmind.core

/**
 * Los íconos de Tabler para elegir uno. Sus nombres están en inglés: las
 * palabras más comunes también se encuentran en español.
 */
class IconSearch(private val names: List<String>) {
    /** Primero los que son o empiezan con lo buscado, y los más cortos; sin nada escrito, unos cuantos de uso común. */
    fun find(query: String, limit: Int = 60): List<String> {
        val terms = NoteSearch.fold(query).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (terms.isEmpty()) return COMMON.take(limit)
        // Cada palabra, como está o traducida; tiene que estar en el nombre.
        val wanted = terms.map { term -> listOf(term) + SPANISH.filterKeys { it.startsWith(term) && term.length > 2 }.values.flatten() }
        return names.asSequence()
            .mapNotNull { name -> rank(name, wanted)?.let { name to it } }
            .sortedWith(compareBy({ it.second }, { it.first.length }, { it.first }))
            .take(limit).map { it.first }.toList()
    }

    private fun rank(name: String, wanted: List<List<String>>): Int? = wanted.maxOf { options ->
        options.minOf { option ->
            when {
                name == option -> 0
                name.startsWith("$option-") -> 1
                "-$option" in name || name.startsWith(option) -> 2
                option in name -> 3
                else -> return@minOf NOT_FOUND
            }
        }
    }.takeIf { it != NOT_FOUND }

    companion object {
        private const val NOT_FOUND = 9

        /** Para temas de notas. */
        val COMMON = listOf(
            "book", "bookmark", "briefcase", "school", "home", "heart", "star", "flag", "bulb", "code",
            "terminal-2", "bug", "database", "cloud", "server", "device-laptop", "device-mobile", "world", "map-pin", "plane",
            "car", "bike", "run", "barbell", "stethoscope", "pill", "apple", "coffee", "chef-hat", "shopping-cart",
            "cash", "chart-line", "calendar", "clock", "alarm", "mail", "message", "phone", "users", "user",
            "friends", "baby-carriage", "dog", "cat", "plant", "leaf", "sun", "moon", "music", "movie",
            "camera", "palette", "brush", "writing", "notes", "quote", "language", "math", "flask", "atom",
            "tool", "hammer", "settings", "lock", "key", "shield", "gift", "confetti", "trophy", "archive",
        )

        private val SPANISH = mapOf(
            "libro" to listOf("book"), "trabajo" to listOf("briefcase"), "escuela" to listOf("school"), "casa" to listOf("home"),
            "corazon" to listOf("heart"), "salud" to listOf("heartbeat", "stethoscope"), "estrella" to listOf("star"), "bandera" to listOf("flag"),
            "idea" to listOf("bulb"), "foco" to listOf("bulb"), "codigo" to listOf("code"), "nube" to listOf("cloud"),
            "servidor" to listOf("server"), "computadora" to listOf("device-laptop", "device-desktop"), "telefono" to listOf("phone", "device-mobile"),
            "mundo" to listOf("world"), "mapa" to listOf("map"), "viaje" to listOf("plane", "luggage"), "avion" to listOf("plane"),
            "carro" to listOf("car"), "coche" to listOf("car"), "bicicleta" to listOf("bike"), "correr" to listOf("run"),
            "ejercicio" to listOf("barbell", "run"), "medicina" to listOf("pill", "stethoscope"), "manzana" to listOf("apple"), "cafe" to listOf("coffee"),
            "cocina" to listOf("chef-hat", "cooker"), "comida" to listOf("tools-kitchen", "bowl"), "compras" to listOf("shopping"), "dinero" to listOf("cash", "coin"),
            "grafica" to listOf("chart"), "calendario" to listOf("calendar"), "reloj" to listOf("clock"), "correo" to listOf("mail"),
            "mensaje" to listOf("message"), "gente" to listOf("users"), "persona" to listOf("user"), "amigos" to listOf("friends", "users"), "familia" to listOf("users-group", "friends"),
            "bebe" to listOf("baby"), "perro" to listOf("dog"), "gato" to listOf("cat"), "planta" to listOf("plant"),
            "hoja" to listOf("leaf"), "arbol" to listOf("tree"), "sol" to listOf("sun"), "luna" to listOf("moon"),
            "musica" to listOf("music"), "pelicula" to listOf("movie"), "camara" to listOf("camera"), "foto" to listOf("photo"),
            "arte" to listOf("palette", "brush"), "escribir" to listOf("writing", "pencil"), "nota" to listOf("note"), "idioma" to listOf("language"),
            "ciencia" to listOf("flask", "atom"), "herramienta" to listOf("tool"), "martillo" to listOf("hammer"), "ajustes" to listOf("settings"),
            "candado" to listOf("lock"), "llave" to listOf("key"), "regalo" to listOf("gift"), "fiesta" to listOf("confetti"),
            "trofeo" to listOf("trophy"), "archivo" to listOf("archive", "file"), "carpeta" to listOf("folder"), "juego" to listOf("device-gamepad", "puzzle"),
        )

        /** Lo que tiene que existir en el set, para las pruebas. */
        internal val known: List<String> get() = COMMON + SPANISH.values.flatten()
    }
}
