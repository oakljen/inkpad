package com.oakljen.inkpad

// ---- Arranging the library: search, shelves, pins and sort order (pure logic, unit-tested) ----

enum class SortOrder(val label: String) {
    RECENT("Recently edited"),
    NAME("Name"),
    CREATED("Date created"),
    PAGES("Most pages"),
}

/** Compares names the way people read them: "Notebook 9" before "Notebook 10", case ignored. */
fun naturalCompare(a: String, b: String): Int {
    var i = 0; var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]; val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            val si = i; val sj = j
            while (i < a.length && a[i].isDigit()) i++
            while (j < b.length && b[j].isDigit()) j++
            val na = a.substring(si, i).trimStart('0'); val nb = b.substring(sj, j).trimStart('0')
            if (na.length != nb.length) return na.length - nb.length
            val c = na.compareTo(nb)
            if (c != 0) return c
        } else {
            val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
            if (c != 0) return c
            i++; j++
        }
    }
    return (a.length - i) - (b.length - j)
}

/**
 * What the library grid shows: notebooks on [shelf] (null = all) whose name or shelf contains [query],
 * pinned ones first, then in [sort] order. In Recent order the notebook just closed ([lastClosedId])
 * leads its group, so a notebook closed by accident is one tap away.
 */
fun arrangeLibrary(
    metas: List<Meta>, query: String, shelf: String?, sort: SortOrder, lastClosedId: String? = null,
): List<Meta> {
    val q = query.trim().lowercase()
    val shown = metas.filter { m ->
        (shelf == null || m.props.shelf == shelf) &&
            (q.isEmpty() || m.title.lowercase().contains(q) || m.props.shelf.lowercase().contains(q))
    }
    val order: Comparator<Meta> = when (sort) {
        SortOrder.RECENT -> compareByDescending<Meta> { it.id == lastClosedId }.thenByDescending { it.modifiedAt }
        SortOrder.NAME -> Comparator { a, b -> naturalCompare(a.title, b.title) }
        SortOrder.CREATED -> compareByDescending { it.createdAt }
        SortOrder.PAGES -> compareByDescending { it.pages }
    }
    return shown.sortedWith(compareByDescending<Meta> { it.props.pinned }.then(order).thenBy { it.id })
}

/** The shelves in use, A to Z, with how many notebooks each holds. */
fun shelvesOf(metas: List<Meta>): List<Pair<String, Int>> =
    metas.map { it.props.shelf }.filter { it.isNotEmpty() }
        .groupingBy { it }.eachCount()
        .toList().sortedWith { a, b -> naturalCompare(a.first, b.first) }

/** A name for a copy that isn't taken yet: "Maths copy", then "Maths copy 2", ... */
fun copyTitle(title: String, taken: Collection<String>): String {
    val lower = taken.map { it.lowercase() }.toSet()
    val base = "$title copy".take(200)
    if (base.lowercase() !in lower) return base
    var n = 2
    while ("$base $n".lowercase() in lower) n++
    return "$base $n"
}
