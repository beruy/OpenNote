package com.opennote.app

data class BuiltInSticker(val id: String, val emoji: String, val name: String, val category: String)

/** Original catalog using the device's emoji artwork, available without a download or account. */
val builtInStickers: List<BuiltInSticker> = listOf(
    "Animals" to "Cat=🐱|Dog=🐶|Rabbit=🐰|Fox=🦊|Bear=🐻|Panda=🐼|Koala=🐨|Tiger=🐯|Lion=🦁|Cow=🐮|Pig=🐷|Frog=🐸|Monkey=🐵|Penguin=🐧|Owl=🦉|Butterfly=🦋",
    "Food" to "Apple=🍎|Pear=🍐|Orange=🍊|Lemon=🍋|Banana=🍌|Watermelon=🍉|Grapes=🍇|Strawberry=🍓|Cherries=🍒|Peach=🍑|Avocado=🥑|Pizza=🍕|Cake=🍰|Cookie=🍪|Coffee=☕|Ice cream=🍦",
    "Nature" to "Sun=☀️|Moon=🌙|Star=⭐|Rainbow=🌈|Cloud=☁️|Rain=🌧️|Snowflake=❄️|Snowman=⛄|Fire=🔥|Flower=🌸|Sunflower=🌻|Rose=🌹|Tulip=🌷|Clover=🍀|Cactus=🌵|Palm tree=🌴",
    "Travel" to "Car=🚗|Bus=🚌|Train=🚂|Airplane=✈️|Rocket=🚀|Sailboat=⛵|Bicycle=🚲|Scooter=🛵|Balloon=🎈|House=🏠|Castle=🏰|Tent=⛺|Mountain=⛰️|Beach=🏖️|World=🌍|Compass=🧭",
    "Study" to "Books=📚|Notebook=📓|Pencil=✏️|Pen=🖊️|Memo=📝|Ruler=📏|Scissors=✂️|Paperclip=📎|Calendar=📅|Clock=⏰|Light bulb=💡|Microscope=🔬|Telescope=🔭|Graduation=🎓|Computer=💻|Check mark=✅",
    "Celebrations" to "Party=🎉|Confetti=🎊|Gift=🎁|Birthday=🎂|Trophy=🏆|Medal=🏅|Crown=👑|Diamond=💎|Heart=❤️|Sparkles=✨|Smile=😊|Laugh=😂|Love=😍|Cool=😎|Thumbs up=👍|Clap=👏",
    "Music" to "Guitar=🎸|Drum=🥁|Piano=🎹|Trumpet=🎺|Saxophone=🎷|Violin=🎻|Microphone=🎤|Headphones=🎧|Music note=🎵|Music notes=🎶|Music score=🎼|Radio=📻|Cinema=🎬|Camera=📷|Palette=🎨|Theater=🎭",
    "Sports" to "Football=⚽|Basketball=🏀|Tennis=🎾|Baseball=⚾|Volleyball=🏐|Rugby=🏉|Pool=🎱|Table tennis=🏓|Badminton=🏸|Hockey=🏒|Golf=⛳|Bowling=🎳|Boxing=🥊|Skateboard=🛹|Target=🎯|Fishing=🎣"
).flatMap { (category, entries) ->
    entries.split('|').map { entry ->
        val (name, emoji) = entry.split('=')
        BuiltInSticker("$category/$name", emoji, name, category)
    }
}

internal fun findStickers(query: String, category: String = "All", recent: List<String> = emptyList()): List<BuiltInSticker> {
    val source = if (category == "Recent") recent.mapNotNull { id -> builtInStickers.find { it.id == id } } else builtInStickers
    return source.filter { (category == "All" || category == "Recent" || it.category == category) &&
        (query.isBlank() || "${it.name} ${it.category} ${it.emoji}".contains(query.trim(), ignoreCase = true)) }
}
