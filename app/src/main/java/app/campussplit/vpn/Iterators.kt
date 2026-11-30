package app.campussplit.vpn

import io.nekohasekai.libbox.NetworkInterfaceIterator
import io.nekohasekai.libbox.StringIterator
import io.nekohasekai.libbox.NetworkInterface as LibboxInterface

class StringArray(values: Iterable<String>) : StringIterator {
    private val items = values.toList()
    private var index = 0

    override fun len(): Int = items.size

    override fun hasNext(): Boolean = index < items.size

    override fun next(): String = items[index++]
}

class InterfaceArray(values: List<LibboxInterface>) : NetworkInterfaceIterator {
    private val items = values
    private var index = 0

    override fun hasNext(): Boolean = index < items.size

    override fun next(): LibboxInterface = items[index++]
}
