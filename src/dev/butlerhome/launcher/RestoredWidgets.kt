package dev.butlerhome.launcher

/** A portable stack keeps its slots while Android issues new host bindings. */
internal object RestoredWidgets {
    /** A replay after a process restart must not append the same binding twice. */
    fun place(ids: MutableList<Int>, id: Int, replacement: Int): Int {
        val old = ids.indexOf(replacement)
        if (replacement < -1 && old >= 0) {
            ids[old] = id
        } else if (id !in ids) {
            ids.add(id)
        }
        return ids.indexOf(id)
    }
}
