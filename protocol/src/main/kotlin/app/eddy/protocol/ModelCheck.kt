package app.eddy.protocol

/** Wheeltop shifting systems, by the names the official app uses. */
enum class EdsModel(val label: String) {
    GEX("EDS GeX"),
    TX("EDS TX"),
    TXR("EDS TXR"),
    TXTT("EDS TXTT"),
    OX2("EDS OX2"),
    OX("EDS OX"),
    UNKNOWN("an unknown model");

    companion object {
        /** The model a name such as `H_NAME` or the Bluetooth name refers to, or null. */
        fun fromName(name: String?): EdsModel? {
            val n = name?.lowercase()?.filter { it.isLetterOrDigit() } ?: return null
            return when {
                "gex" in n -> GEX
                "txtt" in n -> TXTT
                "txr" in n -> TXR
                "edstx" in n -> TX
                "ox2" in n -> OX2
                "edsox" in n -> OX
                else -> null
            }
        }
    }
}

/**
 * Which derailleur this is, and whether Eddy may change its settings.
 *
 * Every Wheeltop model shares the framing and the handshake, but button maps, config keys and
 * the front derailleur differ, and only the EDS GeX has been tested. So Eddy writes only when the
 * config block names a GeX and reports no front derailleur. Anything else is read-only.
 */
data class ModelCheck(val model: EdsModel, val writable: Boolean, val reason: String?) {
    companion object {
        private const val HELP = " Status, backups and export still work. To help add it, export the setup " +
            "(Device tab) and attach it to an issue on GitHub."

        fun of(config: DeviceConfig?, advertisedName: String?): ModelCheck {
            if (config == null) {
                return ModelCheck(
                    EdsModel.fromName(advertisedName) ?: EdsModel.UNKNOWN, false,
                    "Eddy couldn't read the derailleur's configuration, so it can't confirm the model. " +
                        "It won't change anything until it can. Read again to retry.",
                )
            }
            val named = EdsModel.fromName(config.name)
            val model = named ?: EdsModel.fromName(advertisedName) ?: EdsModel.UNKNOWN
            return when {
                named == null -> ModelCheck(
                    model, false,
                    "The derailleur doesn't call itself an EDS GeX" +
                        (config.name?.let { " (it reports “$it”)" } ?: "") +
                        ". Eddy has only been tested on the GeX, so it only reads this one and won't change anything." + HELP,
                )
                named != EdsModel.GEX -> ModelCheck(
                    model, false,
                    "This is an ${model.label}. Eddy has only been tested on the EDS GeX, so it only reads " +
                        "this derailleur and won't change anything." + HELP,
                )
                config.hasFrontDerailleur -> ModelCheck(
                    model, false,
                    "This GeX reports a front derailleur, which Eddy doesn't support. Eddy only reads it " +
                        "and won't change anything." + HELP,
                )
                else -> ModelCheck(model, true, null)
            }
        }
    }
}
