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
     * Cómo quitar a mano el ahorro de batería (D286). Los nombres son los de Android en español, de la
     * versión 11 a la 15: las viejas dicen «No optimizar» y las nuevas «Sin restricciones».
     */
    fun pasosBateria(app: String): List<String> = listOf(
        "Si arriba dice «Sin optimizar», tócalo y elige «Todas las apps».",
        "Busca «$app» en la lista y tócala.",
        "Elige «Sin restricciones» o «No optimizar». Si solo ves «Permitir uso en segundo plano», " +
            "tócalo primero.",
        "Vuelve a esta pantalla: aquí debe decir «Listo».",
    )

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
