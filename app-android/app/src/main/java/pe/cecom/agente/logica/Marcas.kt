package pe.cecom.agente.logica

/**
 * Algunas marcas cierran las apps para ahorrar batería aunque Android las deje funcionar
 * (riesgo 2 de docs/DISENO_F2.md). Aquí están los pasos que el agente debe hacer a mano en su marca.
 * Los nombres de los menús pueden variar un poco según la versión del celular.
 */
object Marcas {

    enum class Familia(val nombre: String) {
        XIAOMI("Xiaomi, Redmi o POCO"),
        SAMSUNG("Samsung"),
        HUAWEI("Huawei"),
        HONOR("Honor"),
        OPPO("OPPO, realme o OnePlus"),
        VIVO("vivo"),
        MOTOROLA("Motorola"),
        OTRA("tu celular"),
    }

    /** La familia de la marca, a partir del fabricante y la marca que informa Android. */
    fun familia(fabricante: String, marca: String = ""): Familia {
        val texto = (fabricante + " " + marca).lowercase()
        return when {
            "xiaomi" in texto || "redmi" in texto || "poco" in texto -> Familia.XIAOMI
            "samsung" in texto -> Familia.SAMSUNG
            "huawei" in texto -> Familia.HUAWEI
            "honor" in texto -> Familia.HONOR
            "oppo" in texto || "realme" in texto || "oneplus" in texto -> Familia.OPPO
            "vivo" in texto || "iqoo" in texto -> Familia.VIVO
            "motorola" in texto || "lenovo" in texto -> Familia.MOTOROLA
            else -> Familia.OTRA
        }
    }

    /**
     * Cómo quitar a mano el ahorro de batería (D286), desde la lista que abre el botón de la revisión.
     * Los nombres son los de Android en español, de la versión 11 a la 17; los de Samsung, Huawei y
     * Honor salen de la ayuda de cada marca.
     */
    fun pasosBateria(familia: Familia, app: String): List<String> = when (familia) {
        Familia.SAMSUNG -> listOf(
            "Toca el filtro de arriba («Aplicaciones no optimizadas») y elige «Todas».",
            "Busca «$app» y apaga su interruptor.",
            "Si no sale esa lista: Ajustes → Aplicaciones → $app → Batería → «Sin restricciones».",
            "Vuelve a esta pantalla: aquí debe decir «Listo».",
        )
        Familia.HUAWEI, Familia.HONOR -> listOf(
            "Toca el filtro de arriba y elige «Todas las aplicaciones».",
            "Busca «$app» y tócala.",
            "Si el título dice «Optimización de batería», elige «No permitir». Si dice «Ignorar " +
                "optimización», elige «Permitir». Confirma con «Aceptar».",
            "Vuelve a esta pantalla: aquí debe decir «Listo». Si dice «Falta», elige la otra opción.",
        )
        else -> listOf(
            "Si no ves la app, toca el filtro de arriba y elige «Todas las apps».",
            "Busca «$app» y tócala.",
            "Elige «No optimizar» o «Sin restricciones» y confirma con «Listo» si aparece ese botón.",
            "Si sale «Permitir uso en segundo plano», no lo apagues; si está apagado, préndelo. Toca una " +
                "vez las letras, no el interruptor, y en la pantalla que se abre elige «Sin restricciones».",
            "Vuelve a esta pantalla: aquí debe decir «Listo».",
        )
    }

    /** Pasos a mano para que la marca no cierre la app durante el turno. Vacío si no hace falta. */
    fun pasos(familia: Familia, app: String): List<String> = when (familia) {
        Familia.XIAOMI -> listOf(
            "Ajustes → Aplicaciones → Administrar aplicaciones → $app.",
            "«Ahorro de batería»: elige «Sin restricciones».",
            "Activa «Inicio automático».",
            "En las apps recientes, mantén presionada la tarjeta de $app y toca el candado para " +
                "que no se cierre al limpiar.",
        )
        Familia.SAMSUNG -> listOf(
            "Ajustes → Aplicaciones → $app → Batería: elige «Sin restricciones».",
            "Ajustes → Batería → Límites de uso en segundo plano: $app no debe estar en " +
                "«Aplicaciones en suspensión» ni en «Aplicaciones en suspensión profunda».",
        )
        Familia.HUAWEI, Familia.HONOR -> listOf(
            "Ajustes → Batería → Inicio de aplicaciones → $app: desactiva «Gestionar " +
                "automáticamente» y deja activadas las tres opciones.",
        )
        Familia.OPPO -> listOf(
            "Ajustes → Aplicaciones → $app → Uso de la batería: permite la actividad en segundo " +
                "plano (o elige «Sin restricciones»).",
            "Activa «Inicio automático» para $app.",
        )
        Familia.VIVO -> listOf(
            "Ajustes → Batería → Consumo en segundo plano → $app: permite el alto consumo en " +
                "segundo plano.",
            "Activa «Inicio automático» para $app.",
        )
        Familia.MOTOROLA, Familia.OTRA -> emptyList()
    }
}
