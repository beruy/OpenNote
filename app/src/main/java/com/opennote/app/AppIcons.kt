package com.opennote.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Original optical-size line icons: 24-unit grid, rounded joins, and consistent negative space. */
enum class AppIcon {
    BACK, NEXT, CHEVRON_DOWN, NOTES, PAGES, ADD_PAGE, SEARCH, BOOKMARK,
    BOOKMARKED, UNDO, REDO, PEN, HIGHLIGHTER, ERASER, LASSO, SHAPE,
    TEXT, IMAGE, TABLE, LIBRARY, RULER, LASER, HAND, MORE,
    OUTLINE, MIC, FIT, ALIGN_LEFT, ALIGN_CENTER, ALIGN_RIGHT, SPLIT, STICKY,
    FOLDER, STAR, TRASH, PLUS, MINUS, GRID, LIST, CLOSE,
    CHECK, COPY, CUT, PASTE, CROP, CUTOUT, ROTATE, FLIP_HORIZONTAL,
    FLIP_VERTICAL, LOCK, UNLOCK, FRONT, BACK_LAYER, SHARE, EXPORT, IMPORT,
    SYNC, SETTINGS, OPACITY, FILL, THICKNESS, LINE_STYLE, ROUNDING, CAMERA,
    VIDEO, PLAY, PAUSE, STOP, SORT, TAG, MOVE, QR,
    LINK, SELECT_ALL, PROTRACTOR, PORTRAIT, LANDSCAPE, BOLD, ITALIC, UNDERLINE,
    STRIKE, RESTORE, CHART, RECTANGLE, ELLIPSE, ARC, CHECKBOX, SCREENSHOT, BRUSH, HOME, TAPE, TRIANGLE_RULER,
    EYE, STACK, NAVIGATION_MENU, SELECT_CIRCLE, ROTATE_LEFT, ROTATE_RIGHT, BACK_ARROW, PLUS_SQUARE, CONNECTOR, SPEAKER
}

private val iconPaths = mapOf(
    AppIcon.SPEAKER to "M4 9.5h3l5-4v13l-5-4H4ZM15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11",
    AppIcon.CONNECTOR to "M5 19h3a2 2 0 0 0 2-2v-4a2 2 0 0 1 2-2h3a2 2 0 0 0 2-2V5m-4 3 4-4 4 4M5 19a2 2 0 1 1-4 0 2 2 0 0 1 4 0",
    AppIcon.PLUS_SQUARE to "M5.5 3.5h13a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2ZM12 7v10m-5-5h10",
    AppIcon.BACK_ARROW to "M20 12H4.5m6.5-6.5L4.5 12l6.5 6.5",
    AppIcon.EYE to "M2.5 12c2.6-4.1 5.8-6.2 9.5-6.2s6.9 2.1 9.5 6.2c-2.6 4.1-5.8 6.2-9.5 6.2S5.1 16.1 2.5 12ZM15 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
    AppIcon.STACK to "M6 5.5h12M8 2.5h8M5.5 9h13a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2Z",
    AppIcon.NAVIGATION_MENU to "m7.5 9 4.5-4.5L16.5 9m-9 6 4.5 4.5 4.5-4.5",
    AppIcon.SELECT_CIRCLE to "M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0Zm-13 0 2.5 2.5 5.5-6",
    AppIcon.ROTATE_LEFT to "M5 9H3V4m0 5 3-3a6 6 0 0 1 9 1M7 11h10a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 17 21H7a1.5 1.5 0 0 1-1.5-1.5v-7A1.5 1.5 0 0 1 7 11Z",
    AppIcon.ROTATE_RIGHT to "M19 9h2V4m0 5-3-3a6 6 0 0 0-9 1M7 11h10a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 17 21H7a1.5 1.5 0 0 1-1.5-1.5v-7A1.5 1.5 0 0 1 7 11Z",
    AppIcon.TAPE to "M3 7h18l-2 3 2 3-2 3 2 3H3l2-3-2-3 2-3-2-3Zm6 3h6m-6 3h6m-6 3h6",
    AppIcon.TRIANGLE_RULER to "M4 3v17h17L4 3Zm4 9v4h4M4 8h2m-2 4h2m-2 4h2m2 4v-2m4 2v-2m4 2v-2",
    AppIcon.HOME to "m3.5 10 8.5-7 8.5 7v9a1.5 1.5 0 0 1-1.5 1.5H5A1.5 1.5 0 0 1 3.5 19ZM9 20.5v-8h6v8",
    AppIcon.BRUSH to "M9 14 18.5 3.5a1.4 1.4 0 0 1 2 2L11 16M9 14l2 2c0 3-2 5-6.5 4.5C6 19 4 18 6 15.5c.8-1 1.8-1.5 3-1.5Z",
    AppIcon.SCREENSHOT to "M8 3H5a2 2 0 0 0-2 2v3m13-5h3a2 2 0 0 1 2 2v3m0 8v3a2 2 0 0 1-2 2h-3m-8 0H5a2 2 0 0 1-2-2v-3M7 7h10v10H7ZM7 14l3-3 3 3 2-2 2 2",
    AppIcon.BACK to "M14.5 5.5 8 12l6.5 6.5",
    AppIcon.NEXT to "m9.5 5.5 6.5 6.5-6.5 6.5",
    AppIcon.CHEVRON_DOWN to "m6.5 9.5 5.5 5 5.5-5",
    AppIcon.NOTES to "M7 3.5h11a2 2 0 0 1 2 2v13a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2Zm1.5 5h8m-8 4h8m-8 4h5M3 7v10",
    AppIcon.PAGES to "M8 3.5h10a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2ZM3 7.5v11a2 2 0 0 0 2 2h11",
    AppIcon.ADD_PAGE to "M14 3.5H7a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8.5l-5-5ZM14 3.5v5h5m-7 3v6m-3-3h6",
    AppIcon.SEARCH to "M17.5 10.5a7 7 0 1 1-14 0 7 7 0 0 1 14 0ZM16 16l4.5 4.5",
    AppIcon.BOOKMARK to "M6.5 20.5v-15a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v15L12 17l-5.5 3.5Z",
    AppIcon.BOOKMARKED to "M6.5 20.5v-15a2 2 0 0 1 2-2h7a2 2 0 0 1 2 2v15L12 17l-5.5 3.5ZM10 9.5l1.5 1.5 3-3",
    AppIcon.UNDO to "m8 4.5-4.5 4.5L8 13.5M4 9h10a5.5 5.5 0 0 1 0 11h-3.5",
    AppIcon.REDO to "m16 4.5 4.5 4.5-4.5 4.5M20 9H10a5.5 5.5 0 0 0 0 11h3.5",
    AppIcon.PEN to "m14.5 4 5.5 5.5M4 20l1.4-5.6L16.5 3.3a1.8 1.8 0 0 1 2.5 0L20.7 5a1.8 1.8 0 0 1 0 2.5L9.6 18.6 4 20Zm1.4-5.6 4.2 4.2M13.5 8.5l-6 6",
    AppIcon.HIGHLIGHTER to "m10.5 6.5 7 7M4 14.5 14.5 4a1.5 1.5 0 0 1 2.1 0L20 7.4a1.5 1.5 0 0 1 0 2.1L9.5 20M4 14.5l5.5 5.5H4v-5.5ZM13 20.5h7",
    AppIcon.ERASER to "m8 9.5 7 7M3.8 13.7l8.9-8.9a1.8 1.8 0 0 1 2.6 0l4.9 4.9a1.8 1.8 0 0 1 0 2.6L12 20.5H9.5l-5.7-4.2a1.8 1.8 0 0 1 0-2.6ZM12 20.5h9",
    AppIcon.LASSO to "M8.5 16.5C5.3 15.7 3 13.4 3 10.5 3 6.6 7 3.5 12 3.5s9 3.1 9 7-4 7-9 7c-1.4 0-2.5-.6-2.5-1.7 0-.9.8-1.5 1.6-1.5 1.3 0 1.9 1.2 1.2 2.7l-2 3.5",
    AppIcon.SHAPE to "M3 19.5 9 9l6 10.5H3ZM20.5 7a4.5 4.5 0 1 1-9 0 4.5 4.5 0 0 1 9 0ZM3 3.5h10v10H3Z",
    AppIcon.TEXT to "M4 3.5h16v17H4ZM7.5 8V6.5h9V8M12 6.5v10m-2.5 0h5",
    AppIcon.IMAGE to "M5.5 4.5h13a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2ZM3.5 16l5-5 4 4 3-3 5 5M8 8h.01",
    AppIcon.TABLE to "M5.5 4.5h13a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2ZM3.5 9.5h17m-11-5v15m5-10v10m-11-5h17",
    AppIcon.LIBRARY to "M3.5 8h17v10.5a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2V8Zm1-3.5h15M7 2h10M9 12h6",
    AppIcon.RULER to "m3.2 14.7 11.5-11.5a1 1 0 0 1 1.4 0l4.7 4.7a1 1 0 0 1 0 1.4L9.3 20.8a1 1 0 0 1-1.4 0l-4.7-4.7a1 1 0 0 1 0-1.4ZM7 11l2 2m1-5 3 3m0-6 2 2",
    AppIcon.LASER to "M12 8.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7Zm0-6v2m0 15v2m-9.5-9.5h2m15 0h2M5.3 5.3l1.4 1.4m10.6 10.6 1.4 1.4m0-13.4-1.4 1.4M6.7 17.3l-1.4 1.4",
    AppIcon.HAND to "M8 12V5.5a1.5 1.5 0 0 1 3 0v6M11 10V4a1.5 1.5 0 0 1 3 0v7m0-1.5V6a1.5 1.5 0 0 1 3 0v6m0-1.5V9a1.5 1.5 0 0 1 3 0v5c0 4-2.5 7-6.5 7h-1C10 21 8.8 20 7.5 18L4 13.5a1.6 1.6 0 0 1 2.4-2.1L8 13",
    AppIcon.MORE to "M5 12h.01M12 12h.01M19 12h.01",
    AppIcon.OUTLINE to "M9 5h11M9 12h11M9 19h7M4 4v2m0 5v2m0 5v2",
    AppIcon.MIC to "M9 6a3 3 0 0 1 6 0v6a3 3 0 0 1-6 0V6ZM5.5 11.5v.5a6.5 6.5 0 0 0 13 0v-.5M12 18.5v3m-3 0h6",
    AppIcon.FIT to "M8 3.5H5.5a2 2 0 0 0-2 2V8m13-4.5h2.5a2 2 0 0 1 2 2V8m0 8v2.5a2 2 0 0 1-2 2H16m-8 0H5.5a2 2 0 0 1-2-2V16M8 8h8v8H8Z",
    AppIcon.ALIGN_LEFT to "M4 5h16M4 10h11M4 15h16M4 20h8",
    AppIcon.ALIGN_CENTER to "M4 5h16M6.5 10h11M4 15h16M8 20h8",
    AppIcon.ALIGN_RIGHT to "M4 5h16M9 10h11M4 15h16M12 20h8",
    AppIcon.SPLIT to "M5.5 4.5h13a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2ZM12 4.5v15",
    AppIcon.STICKY to "M5.5 3.5h13a2 2 0 0 1 2 2v9l-6 6h-9a2 2 0 0 1-2-2v-13a2 2 0 0 1 2-2ZM20.5 14.5h-4a2 2 0 0 0-2 2v4M8 8h8m-8 4h5",
    AppIcon.FOLDER to "M3.5 8V6a2 2 0 0 1 2-2h4l2 3h7a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2V8Zm0 2h17",
    AppIcon.STAR to "m12 3 2.8 5.8 6.4.9-4.6 4.5 1.1 6.3-5.7-3-5.7 3 1.1-6.3-4.6-4.5 6.4-.9L12 3Z",
    AppIcon.TRASH to "M4 6.5h16M9 6.5v-2a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2M6 6.5l.8 12a2 2 0 0 0 2 2h6.4a2 2 0 0 0 2-2l.8-12M10 10.5v6m4-6v6",
    AppIcon.PLUS to "M12 5v14M5 12h14",
    AppIcon.MINUS to "M5 12h14",
    AppIcon.GRID to "M5 4h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Zm10 0h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1ZM5 14h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1Zm10 0h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1Z",
    AppIcon.LIST to "M9 5h11M9 12h11M9 19h11M4 5h.01M4 12h.01M4 19h.01",
    AppIcon.CLOSE to "m6 6 12 12M18 6 6 18",
    AppIcon.CHECK to "m5 12 4.5 4.5L19 7",
    AppIcon.COPY to "M9 8h9.5a2 2 0 0 1 2 2v8.5a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2ZM15.5 4H5.5a2 2 0 0 0-2 2v10",
    AppIcon.CUT to "M8 17.5a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0Zm0-11a2.5 2.5 0 1 1-5 0 2.5 2.5 0 0 1 5 0ZM7.5 8l13 12M7.5 16l13-12",
    AppIcon.PASTE to "M9 5H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2h-3M10 3h4a1 1 0 0 1 1 1v3H9V4a1 1 0 0 1 1-1Zm-2 9h8m-8 4h5",
    AppIcon.CROP to "M7 3v12a2 2 0 0 0 2 2h12M3 7h12a2 2 0 0 1 2 2v12",
    AppIcon.CUTOUT to "M12 3.5 13.8 9l5.7 1.8-5.7 1.8-1.8 5.7-1.8-5.7-5.7-1.8L10.2 9 12 3.5ZM19 3v3m-1.5-1.5h3M5 17v4m-2-2h4",
    AppIcon.ROTATE to "M5 7.5a8 8 0 1 1-1 9M5 3.5v4h4M9 10h6v6H9Z",
    AppIcon.FLIP_HORIZONTAL to "M12 3v2m0 3v2m0 4v2m0 3v2M3.5 7.5 8.5 12l-5 4.5v-9Zm17 0-5 4.5 5 4.5v-9Z",
    AppIcon.FLIP_VERTICAL to "M3 12h2m3 0h2m4 0h2m3 0h2M7.5 3.5l4.5 5 4.5-5h-9Zm0 17 4.5-5 4.5 5h-9Z",
    AppIcon.LOCK to "M6 10h12a1 1 0 0 1 1 1v8.5a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V11a1 1 0 0 1 1-1Zm2 0V7a4 4 0 0 1 8 0v3M12 14v3",
    AppIcon.UNLOCK to "M6 10h12a1 1 0 0 1 1 1v8.5a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V11a1 1 0 0 1 1-1Zm2 0V7a4 4 0 0 1 7.5-2M12 14v3",
    AppIcon.FRONT to "M5 4h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Zm5 14v2h10V10h-2",
    AppIcon.BACK_LAYER to "M10 9h9a1 1 0 0 1 1 1v9a1 1 0 0 1-1 1h-9a1 1 0 0 1-1-1v-9a1 1 0 0 1 1-1ZM6 15H4V4h11v2",
    AppIcon.SHARE to "M15 7.5 9 11m0 2 6 3.5M21 5.5a3 3 0 1 1-6 0 3 3 0 0 1 6 0ZM9 12a3 3 0 1 1-6 0 3 3 0 0 1 6 0Zm12 6.5a3 3 0 1 1-6 0 3 3 0 0 1 6 0Z",
    AppIcon.EXPORT to "M8 8H5a1 1 0 0 0-1 1v10a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1V9a1 1 0 0 0-1-1h-3M12 15V3m-4 4 4-4 4 4",
    AppIcon.IMPORT to "M8 16H5a1 1 0 0 0-1 1v3h16v-3a1 1 0 0 0-1-1h-3M12 3v11m-4-4 4 4 4-4",
    AppIcon.SYNC to "M4 9a8 8 0 0 1 13.5-3.5L20 8m0-5v5h-5M20 15A8 8 0 0 1 6.5 18.5L4 16m0 5v-5h5",
    AppIcon.SETTINGS to "M5 6h14M5 12h14M5 18h14M9 3.5v5M15 9.5v5M10 15.5v5",
    AppIcon.OPACITY to "M12 3C9 7 5.5 10.2 5.5 14a6.5 6.5 0 0 0 13 0C18.5 10.2 15 7 12 3ZM12 8v11",
    AppIcon.FILL to "m5 11 7-7 7 7-7 7-7-7ZM9 3l6 6M4 21h16m0-7c-1 1.3-1.5 2.2-1.5 3a1.5 1.5 0 0 0 3 0c0-.8-.5-1.7-1.5-3Z",
    AppIcon.THICKNESS to "M4 6h16M4 12h16M4 17.5h16v2H4Z",
    AppIcon.LINE_STYLE to "M3 7c3-5 5 5 9 0s6 5 9 0M3 17h3m3 0h3m3 0h3m3 0h.01",
    AppIcon.ROUNDING to "M4 20V10a6 6 0 0 1 6-6h10M4 4v.01M10 20V10h10",
    AppIcon.CAMERA to "M8 6l2-2h4l2 2h3a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h3Zm8 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0Z",
    AppIcon.VIDEO to "M5 4.5h14a2 2 0 0 1 2 2v11a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-11a2 2 0 0 1 2-2Zm5 4v7l5-3.5-5-3.5Z",
    AppIcon.PLAY to "m9 5 10 7-10 7V5Z",
    AppIcon.PAUSE to "M8 5v14M16 5v14",
    AppIcon.STOP to "M6 5h12a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V6a1 1 0 0 1 1-1Z",
    AppIcon.SORT to "M8 4v16m-4-4 4 4 4-4M14 5h6m-6 5h4m-4 5h2",
    AppIcon.TAG to "M4 4h8l8 8a2 2 0 0 1 0 2.8L14.8 20a2 2 0 0 1-2.8 0l-8-8V4Zm4 4h.01",
    AppIcon.MOVE to "M12 3v18M3 12h18M9 6l3-3 3 3m-6 12 3 3 3-3M6 9l-3 3 3 3m12-6 3 3-3 3",
    AppIcon.QR to "M4 4h6v6H4V4Zm10 0h6v6h-6V4ZM4 14h6v6H4v-6Zm10 0h2v2h4m-6 2v2h3m3-1v1m0-6v.01",
    AppIcon.LINK to "m9 15 6-6M8 13l-2 2a3 3 0 0 0 4 4l3-3M11 8l3-3a3 3 0 0 1 4 4l-2 2",
    AppIcon.SELECT_ALL to "M3 8V4a1 1 0 0 1 1-1h4m8 0h4a1 1 0 0 1 1 1v4m0 8v4a1 1 0 0 1-1 1h-4m-8 0H4a1 1 0 0 1-1-1v-4M8 8h8v8H8Z",
    AppIcon.PROTRACTOR to "M3 18a9 9 0 0 1 18 0H3Zm9-9v3m-6 1 2 2m10-2-2 2M12 18l4-6",
    AppIcon.PORTRAIT to "M7 3h10a1 1 0 0 1 1 1v16a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1Z",
    AppIcon.LANDSCAPE to "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1Z",
    AppIcon.BOLD to "M7 4h6a4 4 0 0 1 0 8H7V4Zm0 8h7a4 4 0 0 1 0 8H7v-8Z",
    AppIcon.ITALIC to "M10 4h8M6 20h8M14 4l-4 16",
    AppIcon.UNDERLINE to "M6 4v8a6 6 0 0 0 12 0V4M4 21h16",
    AppIcon.STRIKE to "M17 5c-3-2.5-10-1.5-10 2 0 2.5 3 3 6 4M4 12h16M7 18c3 3 10 2 10-1 0-1.2-.8-2-2-2.5",
    AppIcon.RESTORE to "M4 10a8 8 0 1 1 1 8M4 5v5h5M12 7v5l3 2",
    AppIcon.CHART to "M4 4v16h17M8 16v-4m5 4V6m5 10V9",
    AppIcon.RECTANGLE to "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Z",
    AppIcon.ELLIPSE to "M21 12a9 7 0 1 1-18 0 9 7 0 0 1 18 0Z",
    AppIcon.ARC to "M12 12h9a9 9 0 0 1-9 9v-9Z",
    AppIcon.CHECKBOX to "M5 4h14a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Zm3 8 3 3 5-6"
)

/** Decorative by default; icon-only controls supply a description on the parent or here. */
@Composable
internal fun AppGlyph(icon: AppIcon, modifier: Modifier = Modifier, color: Color = LocalContentColor.current,
    accent: Color = color, description: String? = null) {
    val path = remember(icon) { PathParser().parsePathString(iconPaths.getValue(icon)).toPath() }
    Canvas(modifier.size(22.dp).then(if (description == null) Modifier else Modifier.semantics {
        contentDescription = description
    })) {
        val unit = size.minDimension / 24f
        translate((size.width - 24 * unit) / 2, (size.height - 24 * unit) / 2) {
            scale(unit, unit, Offset.Zero) {
                val stroke = Stroke(1.65f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawPath(path, color, style = stroke)
                when (icon) {
                    AppIcon.PEN -> drawLine(accent, Offset(5.8f, 17.8f), Offset(8.2f, 17.2f), 2.2f, StrokeCap.Round)
                    AppIcon.HIGHLIGHTER -> drawLine(accent, Offset(4.5f, 21.5f), Offset(10.5f, 21.5f), 2f, StrokeCap.Round)
                    AppIcon.LASER -> drawCircle(accent, 1.7f, Offset(12f, 12f))
                    AppIcon.BOOKMARKED -> drawLine(accent, Offset(10f, 9.5f), Offset(11.5f, 11f), 1.65f, StrokeCap.Round)
                    AppIcon.MORE -> for (x in listOf(5f, 12f, 19f)) drawCircle(color, 1.35f, Offset(x, 12f))
                    else -> Unit
                }
            }
        }
    }
}

/** Icon plus visible label for action buttons; colors follow the enclosing control. */
@Composable
internal fun AppActionLabel(icon: AppIcon, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        AppGlyph(icon, Modifier.size(19.dp))
        Text(label)
    }
}
