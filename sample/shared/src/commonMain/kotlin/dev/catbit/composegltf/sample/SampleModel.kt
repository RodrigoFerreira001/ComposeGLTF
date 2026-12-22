package dev.catbit.composegltf.sample

import androidx.compose.ui.graphics.Color

/** A color to paint parts with, and what it stands for. */
data class Tag(val label: String, val color: Color)

private val inspection = listOf(
    Tag("Approved", Color(0xFF43A047)),
    Tag("Repair", Color(0xFFFBC02D)),
    Tag("Replace", Color(0xFFE53935)),
    Tag("Review", Color(0xFF8E5BD9)),
)

private val colors = listOf(
    Tag("Red", Color(0xFFE53935)),
    Tag("Amber", Color(0xFFFFB300)),
    Tag("Green", Color(0xFF43A047)),
    Tag("Blue", Color(0xFF1E88E5)),
)

/** The models of the sample. See their licenses in shared/src/commonMain/composeResources/files/models/README.md. */
enum class SampleModel(val title: String, val credit: String, file: String, val tags: List<Tag> = colors) {
    SteelHall("Steel hall", "Hal Noorderkempen © 2026 Field-Viewer, CC BY 4.0", "steel_hall", inspection),
    FlightHelmet("Flight helmet", "Microsoft and Gary Hsu, CC0", "flight_helmet"),
    Chess("Chess set", "A Beautiful Game © 2020 ASWF, © 2022 Ed Mackey, CC BY 4.0", "chess"),
    ToyCar("Toy car", "Guido Odendahl and Eric Chadwick, CC0", "toy_car"),
    BoomBox("Boom box", "Microsoft, CC0", "boom_box"),
    Avocado("Avocado", "Microsoft, CC0", "avocado");

    val path = "files/models/$file.glb"
}
