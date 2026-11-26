package app.eddy.ble

/** One advertising device seen while scanning; [likelyEds] if it looks like a Wheeltop EDS. */
data class ScanHit(val address: String, val name: String?, val rssi: Int, val likelyEds: Boolean)
