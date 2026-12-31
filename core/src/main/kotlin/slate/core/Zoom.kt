package slate.core

/** One of the Bluetooth services a recorder may offer. */
class ZoomService(val service: String, val notify: String, val write: String)

/** The read-only part of the F8n Pro protocol. This app never sends anything that changes the recorder. */
object Zoom {
    const val SERVICE = "70bcfdf1-3600-185b-d562-b64c851dc87d"
    const val NOTIFY = "69abc935-4eb8-982e-6e55-b812ef754bbf"
    const val WRITE = "22eb6fbe-75e4-c334-f1ce-73b59c6847e0"
    const val FLOW = "064131ea-592c-3ad9-4f8f-71db1b192828"
    const val HANDSHAKE_GAP_MS = 30L

    /** The F8n Pro, and two of the BTA-1 adapter, measured on an F6 and an H6studio by LifoSuello/F6-Remote (MIT). We have not tried an F6. */
    val SERVICES = listOf(ZoomService(SERVICE, NOTIFY, WRITE),
        ZoomService("5e981594-cd7d-4201-86b9-560cf375abae", "4076b47f-130b-407c-a2f4-d52945cb84b5", "cbeb8809-028a-4195-b4a5-762ff6e500a9"),
        ZoomService("530ca1f1-ae57-208b-d745-7e1550e00cc3", "3dd03220-904f-ddae-be4c-c3209199ab2d", "a81759ef-a552-789f-8347-b53abb5e631e"))
    /** The F6 needs time to answer each part. */
    const val F6_GAP_MS = 300L
    fun isF6(f: Frame) = f.command == 0xBB && "F6" in f.payload.filter { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() }
    /** What is left of the greeting when the recorder has said that it is an F6. The version is the one its own app gives. */
    val F6_HANDSHAKE: List<Frame> by lazy { listOf(Frame(0xD1, IntArray(18).also { p -> "1.3.0.40".forEachIndexed { i, c -> p[i] = c.code } }), Frame.of(0xD2), Frame.of(0xA7), Frame.of(0x91), Frame.of(0x93)) +
        (0x8A..0x90).map { Frame.of(it, 1) } + Frame.of(0xCA) }

    /** Every notification is answered, otherwise our recorder stops sending. */
    val ACK = Frame.of(0x80, 0x00)
    /** Asks for source and frame rate. The answer, 94, is also used to time the round trip. */
    val ASK_RATE = Frame.of(0x93)

    private val VERSION = Frame(0xD1, IntArray(18).also { p -> "2.3.1".forEachIndexed { i, c -> p[i] = c.code } })
    /** Works on our F8n Pro. The recorder ignores a client that leaves parts out. */
    val HANDSHAKE: List<Frame> = listOf(
        VERSION, Frame.of(0xB6), Frame.of(0xBA), VERSION, Frame.of(0xD2), Frame.of(0xA7), Frame.of(0x91), Frame.of(0x93),
        Frame.of(0x95, 0), Frame.of(0x95, 1), Frame.of(0x97, 0), Frame.of(0x97, 1), Frame.of(0x99, 0), Frame.of(0x99, 1),
        Frame.of(0x9B), Frame.of(0x9D), Frame.of(0xC5), Frame.of(0xCE), Frame.of(0xC8), Frame.of(0xAB), Frame.of(0xAE),
        Frame.of(0x8A, 1), Frame.of(0x8B, 1), Frame.of(0x8C, 1), Frame.of(0x8D, 1), Frame.of(0x8E, 1), Frame.of(0x8F, 1), Frame.of(0x90, 1),
        Frame.of(0xE0, 0x00, 0), Frame.of(0xE0, 0x01, 0), Frame.of(0xE0, 0x02, 0), Frame.of(0xE0, 0x41, 0), Frame.of(0xE0, 0x69, 0),
        Frame.of(0xE0, 0x78, 0), Frame.of(0xE0, 0x14, 1), Frame.of(0xE8, 0x15, 1), Frame.of(0xE0, 0x17, 1), Frame.of(0xE0, 0x18, 1), Frame.of(0xCA),
    )
    /** Behind a BTA-1 there may be an F6, so the first thing is to ask what it is, slowly. */
    fun greeting(s: ZoomService) = if (s == SERVICES[0]) HANDSHAKE else HANDSHAKE.drop(1)
}

/** What the slate needs from the recorder. Null means not known. */
data class Heard(
    val rate: Rate? = null,
    /** True when the recorder follows an external timecode source. */
    val external: Boolean? = null,
    val take: String? = null,
    val recordState: Boolean = false,
    val counterAt: Double? = null,
) {
    /** The state message can be out of date, so the running counter has to agree. */
    fun recording(now: Double) = recordState && counterAt != null && now - counterAt < 2500
}

data class Tc(val h: Int, val m: Int, val s: Int, val f: Int)

fun timecode(f: Frame): Tc? {
    val p = f.payload
    if (f.command != 0x87 || p.size < 4 || p[0] > 29 || p[1] > 59 || p[2] > 59 || p[3] > 23) return null // 7F: no timecode
    return Tc(p[3], p[2], p[1], p[0])
}

fun Heard.hear(f: Frame, now: Double): Heard {
    val p = f.payload
    fun text(from: Int) = p.drop(from).takeWhile { it in 0x20..0x7E }.joinToString("") { it.toChar().toString() }.trim()
    return when (f.command) {
        0x94 -> if (p.size < 2) this else copy(rate = Rate.entries.getOrNull(p[1]) ?: rate, external = when (p[0]) { 1 -> false; 2 -> true; else -> null })
        0x92 -> if (p.isEmpty()) this else copy(recordState = p[0] == 1)
        0x86 -> copy(counterAt = now)
        0xBF, 0xC0 -> if (p.size >= 4 && p[0] == 0) copy(take = text(4)) else if (p.size >= 2 && p[0] > 0) copy(take = take.orEmpty() + text(1)) else this
        else -> this
    }
}
