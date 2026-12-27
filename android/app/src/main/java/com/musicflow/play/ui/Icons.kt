package com.musicflow.play.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The same icons as the web page (24 x 24 SVG paths), plus a few for the DJ mode and the settings. */
object Ic {
    private fun icon(name: String, d: String): ImageVector = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .addPath(addPathNodes(d), fill = SolidColor(Color.Black)).build()

    val eq by lazy { icon("eq", "M5 3h2v6h2v3H3V9h2zm0 10h2v8H5zm6-10h2v10h2v3H9v-3h2zm0 16h2v2h-2zm6-16h2v3h2v3h-6V6h2zm0 8h2v10h-2z") }
    val star by lazy { icon("star", "m12 3.6 2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.2-4.1 5.8-.8zm0 4.5-1.3 2.7-3 .4 2.2 2.1-.5 3 2.6-1.4 2.6 1.4-.5-3 2.2-2.1-3-.4z") }
    val starFilled by lazy { icon("star-f", "m12 3.6 2.6 5.3 5.8.8-4.2 4.1 1 5.8L12 16.9l-5.2 2.7 1-5.8-4.2-4.1 5.8-.8z") }
    val chart by lazy { icon("chart", "M4 20V10h3v10zm6.5 0V4h3v16zM17 20v-7h3v7z") }
    val cast by lazy { icon("cast", "M21 3H3a2 2 0 0 0-2 2v3h2V5h18v14h-7v2h7a2 2 0 0 0 2-2V5a2 2 0 0 0-2-2zM1 18v3h3a3 3 0 0 0-3-3zm0-4v2a5 5 0 0 1 5 5h2a7 7 0 0 0-7-7zm0-4v2a9 9 0 0 1 9 9h2A11 11 0 0 0 1 10z") }
    val video by lazy { icon("video", "M17 10.5V7a1 1 0 0 0-1-1H4a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-3.5l4 4v-11z") }
    val car by lazy { icon("car", "M18.9 6c-.2-.6-.8-1-1.4-1h-11c-.7 0-1.2.4-1.4 1L3 12v8c0 .6.4 1 1 1h1c.6 0 1-.4 1-1v-1h12v1c0 .6.4 1 1 1h1c.6 0 1-.4 1-1v-8zM6.5 16a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm11 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zM5 11l1.5-4.5h11L19 11z") }
    val expand by lazy { icon("expand", "M4 4h6v2H6v4H4zm10 0h6v6h-2V6h-4zM4 14h2v4h4v2H4zm14 0h2v6h-6v-2h4z") }
    val mic by lazy { icon("mic", "M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zm5-3a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.9V21h2v-3.1A7 7 0 0 0 19 11z") }
    val moon by lazy { icon("moon", "M20.7 14.6A8.6 8.6 0 0 1 9.4 3.3 9 9 0 1 0 20.7 14.6z") }
    val home by lazy { icon("home", "M12 3.2 3 10v10.2c0 .7.5 1.2 1.2 1.2H9v-6.2h6v6.2h4.8c.7 0 1.2-.5 1.2-1.2V10z") }
    val library by lazy { icon("library", "M4 3h3v18H4zm5 0h3v18H9zm5.2 1.3 2.9-.8 4.6 17.1-2.9.8z") }
    val play by lazy { icon("play", "M8 5.5v13a1 1 0 0 0 1.5.86l10.5-6.5a1 1 0 0 0 0-1.72L9.5 4.64A1 1 0 0 0 8 5.5z") }
    val pause by lazy { icon("pause", "M7.2 5h1.6A1.2 1.2 0 0 1 10 6.2v11.6A1.2 1.2 0 0 1 8.8 19H7.2A1.2 1.2 0 0 1 6 17.8V6.2A1.2 1.2 0 0 1 7.2 5zm8 0h1.6A1.2 1.2 0 0 1 18 6.2v11.6a1.2 1.2 0 0 1-1.2 1.2h-1.6a1.2 1.2 0 0 1-1.2-1.2V6.2A1.2 1.2 0 0 1 15.2 5z") }
    val next by lazy { icon("next", "M5 6.2v11.6a.9.9 0 0 0 1.4.75L15 12.75a.9.9 0 0 0 0-1.5L6.4 5.45A.9.9 0 0 0 5 6.2zM17 5h2v14h-2z") }
    /** Round arrows of "back 15 s" and "forward 15 s" (the number is written over them). */
    val back15 by lazy { icon("back15", "M12 5V2L7 6l5 4V7a6 6 0 1 1-6 6H4a8 8 0 1 0 8-8z") }
    val ahead15 by lazy { icon("ahead15", "M12 5V2l5 4-5 4V7a6 6 0 1 0 6 6h2a8 8 0 1 1-8-8z") }
    val prev by lazy { icon("prev", "M19 6.2v11.6a.9.9 0 0 1-1.4.75L9 12.75a.9.9 0 0 1 0-1.5l8.6-5.8A.9.9 0 0 1 19 6.2zM5 5h2v14H5z") }
    val shuffle by lazy { icon("shuffle", "M17 3l4 4-4 4V8h-2.2c-1 0-1.9.5-2.5 1.3l-5.6 7.9A4.9 4.9 0 0 1 2.7 19H2v-2h.7c1 0 1.9-.5 2.5-1.3l5.6-7.9A4.9 4.9 0 0 1 14.8 6H17V3zM2 5h.7a4.9 4.9 0 0 1 4 2.1l1 1.4-1.2 1.7-1.4-1.9A2.9 2.9 0 0 0 2.7 7H2V5zm15 8l4 4-4 4v-3h-2.2a4.9 4.9 0 0 1-4-2.1l-1-1.4 1.2-1.7 1.4 1.9c.5.8 1.5 1.3 2.4 1.3H17v-3z") }
    val repeat by lazy { icon("repeat", "M17 2l4 4-4 4V7H7a2 2 0 0 0-2 2v3H3V9a4 4 0 0 1 4-4h10V2zM7 22l-4-4 4-4v3h10a2 2 0 0 0 2-2v-3h2v3a4 4 0 0 1-4 4H7v3z") }
    val heart by lazy { icon("heart", "M12 20.7l-1.3-1.2C5.8 15.1 3 12.5 3 9.2 3 6.6 5 4.5 7.6 4.5c1.7 0 3.3.8 4.4 2 1.1-1.2 2.7-2 4.4-2C19 4.5 21 6.6 21 9.2c0 3.3-2.8 5.9-7.7 10.3L12 20.7zm0-2.7c4.4-4 7-6.3 7-8.8 0-1.6-1.2-2.7-2.6-2.7-1.1 0-2.2.7-2.6 1.7h-3.6c-.4-1-1.5-1.7-2.6-1.7C6.2 6.5 5 7.6 5 9.2c0 2.5 2.6 4.8 7 8.8z") }
    val heartFilled by lazy { icon("heart-f", "M12 20.7l-1.3-1.2C5.8 15.1 3 12.5 3 9.2 3 6.6 5 4.5 7.6 4.5c1.7 0 3.3.8 4.4 2 1.1-1.2 2.7-2 4.4-2C19 4.5 21 6.6 21 9.2c0 3.3-2.8 5.9-7.7 10.3L12 20.7z") }
    val lyrics by lazy { icon("lyrics", "M4 4h16a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H8l-4 4V5a1 1 0 0 1 1-1zm2 2v10.2L7.2 15H19V6H6zm2 2h8v2H8V8zm0 3h5v2H8v-2z") }
    val queue by lazy { icon("queue", "M3 5h13v2H3V5zm0 4h13v2H3V9zm0 4h8v2H3v-2zm12 0l6 3.5-6 3.5v-7z") }
    val vol by lazy { icon("vol", "M4 9h4l5-4v14l-5-4H4V9zm11.5 3a3.5 3.5 0 0 0-2-3.2v6.4a3.5 3.5 0 0 0 2-3.2zM13.5 4.3v2a6 6 0 0 1 0 11.4v2a8 8 0 0 0 0-15.4z") }
    val mute by lazy { icon("mute", "M4 9h4l5-4v14l-5-4H4V9zm12.3.3l1.4-1.4 2 2 2-2 1.4 1.4-2 2 2 2-1.4 1.4-2-2-2 2-1.4-1.4 2-2-2-2z") }
    val note by lazy { icon("note", "M10 4l10-2v13.5a3.5 3.5 0 1 1-2-3.16V6.4l-6 1.2v9.9A3.5 3.5 0 1 1 10 14.34V4z") }
    val person by lazy { icon("person", "M12 12a4.5 4.5 0 1 0 0-9 4.5 4.5 0 0 0 0 9zm0 2c-4 0-8 2-8 5v2h16v-2c0-3-4-5-8-5z") }
    val album by lazy { icon("album", "M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20zm0 13.5a3.5 3.5 0 1 1 0-7 3.5 3.5 0 0 1 0 7zm0-5a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3z") }
    val list by lazy { icon("list", "M3 5h18v2H3V5zm0 6h12v2H3v-2zm0 6h12v2H3v-2zm15-4v-2l5 3.5-5 3.5v-2z") }
    val search by lazy { icon("search", "M10 3a7 7 0 0 1 5.6 11.2l5.1 5.1-1.4 1.4-5.1-5.1A7 7 0 1 1 10 3zm0 2a5 5 0 1 0 0 10 5 5 0 0 0 0-10z") }
    val gear by lazy { icon("gear", "M13.7 2l.5 2.6c.6.2 1.2.5 1.7.9l2.5-.9 1.7 3-2 1.7a7 7 0 0 1 0 2l2 1.7-1.7 3-2.5-.9c-.5.4-1.1.7-1.7.9l-.5 2.6h-3.4l-.5-2.6c-.6-.2-1.2-.5-1.7-.9l-2.5.9-1.7-3 2-1.7a7 7 0 0 1 0-2l-2-1.7 1.7-3 2.5.9c.5-.4 1.1-.7 1.7-.9l.5-2.6h3.4zM12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6z") }
    val more by lazy { icon("more", "M12 3a2 2 0 1 1 0 4 2 2 0 0 1 0-4zm0 7a2 2 0 1 1 0 4 2 2 0 0 1 0-4zm0 7a2 2 0 1 1 0 4 2 2 0 0 1 0-4z") }
    val sort by lazy { icon("sort", "M3 6h18v2H3zM3 11h12v2H3zM3 16h6v2H3z") }
    val down by lazy { icon("down", "M5.6 8.3L12 14.6l6.4-6.3 1.4 1.4L12 17.5 4.2 9.7z") }
    val plus by lazy { icon("plus", "M11 4h2v7h7v2h-7v7h-2v-7H4v-2h7z") }
    val up by lazy { icon("up", "M12 6.5l7.8 7.8-1.4 1.4L12 9.4l-6.4 6.3-1.4-1.4z") }
    val close by lazy { icon("close", "M6.4 5l5.6 5.6L17.6 5 19 6.4 13.4 12l5.6 5.6-1.4 1.4-5.6-5.6L6.4 19 5 17.6 10.6 12 5 6.4z") }
    val playnext by lazy { icon("playnext", "M3 5h13v2H3V5zm0 4h9v2H3V9zm11 0l7 5-7 5V9zM3 13h9v2H3v-2z") }
    val folder by lazy { icon("folder", "M3 5a1 1 0 0 1 1-1h6l2 2h8a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5z") }
    val refresh by lazy { icon("refresh", "M12 4a8 8 0 0 1 7.4 5H17v2h6V5h-2v2.3A10 10 0 1 0 22 12h-2a8 8 0 1 1-8-8z") }
    val edit by lazy { icon("edit", "M4 17.2V20h2.8l9.4-9.4-2.8-2.8L4 17.2zM19.7 7.1a1 1 0 0 0 0-1.4l-1.4-1.4a1 1 0 0 0-1.4 0l-1.3 1.3 2.8 2.8 1.3-1.3z") }
    val download by lazy { icon("download", "M11 3h2v10.2l3.6-3.6 1.4 1.4-6 6-6-6 1.4-1.4 3.6 3.6V3zM4 19h16v2H4v-2z") }
    val trash by lazy { icon("trash", "M9 3h6l1 2h4v2H4V5h4l1-2zM6 8h12l-1 13H7L6 8z") }
    val dj by lazy { icon("dj", "M12 2a10 10 0 1 1 0 20 10 10 0 0 1 0-20zm0 2a8 8 0 1 0 0 16 8 8 0 0 0 0-16zm0 4a4 4 0 1 1 0 8 4 4 0 0 1 0-8zm0 3a1 1 0 1 0 0 2 1 1 0 0 0 0-2zM18.5 3.5l2 1-4.2 8.4-1.8-.9z") }
    val reorder by lazy { icon("reorder", "M12 3l4 4h-3v4h-2V7H8l4-4zm-1 10h2v4h3l-4 4-4-4h3v-4z") }
    val sync by lazy { icon("sync", "M12 4a8 8 0 0 1 7.4 5H22l-3.5 4L15 9h2.2A6 6 0 0 0 6.3 10.1l-1.9-.6A8 8 0 0 1 12 4zm-6.5 7L9 15H6.8a6 6 0 0 0 10.9 1.1l1.9.6A8 8 0 0 1 4.6 15H2z") }
    val loop by lazy { icon("loop", "M7 7h10a5 5 0 0 1 0 10h-1v-2h1a3 3 0 0 0 0-6H7v3L3 8l4-4zm10 10H7a5 5 0 0 1 0-10h1v2H7a3 3 0 0 0 0 6h10v-3l4 4-4 4z") }
    val bolt by lazy { icon("bolt", "M13 2 4 14h6l-1 8 9-12h-6z") }
    val palette by lazy { icon("palette", "M12 3a9 9 0 0 0 0 18c1.1 0 1.8-.8 1.8-1.8 0-.5-.2-.9-.5-1.2-.3-.3-.5-.8-.5-1.2 0-1 .8-1.8 1.8-1.8H17a4 4 0 0 0 4-4c0-4.4-4-8-9-8zM6.5 12a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm3-4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm5 0a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3zm3 4a1.5 1.5 0 1 1 0-3 1.5 1.5 0 0 1 0 3z") }
    val info by lazy { icon("info", "M12 2a10 10 0 1 1 0 20 10 10 0 0 1 0-20zm-1 8v7h2v-7zm0-3v2h2V7z") }
    val storage by lazy { icon("storage", "M4 4h16v6H4zm2 2v2h2V6zM4 14h16v6H4zm2 2v2h2v-2z") }
    val timer by lazy { icon("timer", "M9 1h6v2H9zm3 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18zm0 2a7 7 0 1 0 0 14 7 7 0 0 0 0-14zm-1 2h2v5.4l3.2 1.9-1 1.7L11 14.6z") }
    val headphones by lazy { icon("headphones", "M12 3a9 9 0 0 0-9 9v7a2 2 0 0 0 2 2h3v-8H5v-1a7 7 0 0 1 14 0v1h-3v8h3a2 2 0 0 0 2-2v-7a9 9 0 0 0-9-9z") }
    val back by lazy { icon("back", "M15.4 4.6 17 6.2 11.2 12l5.8 5.8-1.6 1.6L8 12z") }
    val check by lazy { icon("check", "M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z") }
    val send by lazy { icon("send", "M3 20.5l18-8.5L3 3.5v6.6l12.5 1.9L3 13.9z") }
    val wave by lazy { icon("wave", "M3 11h2v2H3zm3-3h2v8H6zm3-4h2v16H9zm3 6h2v4h-2zm3-3h2v10h-2zm3 2h2v6h-2z") }
    val grid by lazy { icon("grid", "M3 3h8v8H3zm2 2v4h4V5zm8-2h8v8h-8zm2 2v4h4V5zM3 13h8v8H3zm2 2v4h4v-4zm8-2h8v8h-8zm2 2v4h4v-4z") }
    val record by lazy { icon("record", "M12 6a6 6 0 1 1 0 12 6 6 0 0 1 0-12z") }
    val cue by lazy { icon("cue", "M5 4h3v16H5zm5 0 10 8-10 8z") }
    val pin by lazy { icon("pin", "M16 9V4h1V2H7v2h1v5c0 1.7-1.3 3-3 3v2h6v7l1 1 1-1v-7h6v-2c-1.7 0-3-1.3-3-3z") }
    val minus by lazy { icon("minus", "M5 11h14v2H5z") }
    val radio by lazy { icon("radio", "M3.6 8.1 17.6 2.6l.7 1.9L9 8h11a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V9c0-.4.2-.7.6-.9zM8 12.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5zm5-.5v2h5v-2zm0 3.5v2h5v-2z") }
    val hand by lazy { icon("hand", "M12 2a10 10 0 1 1 0 20 10 10 0 0 1 0-20zm0 7a3 3 0 1 0 0 6 3 3 0 0 0 0-6z") }
}
