package com.example.piliplus.feature.browse

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class ReplyTreeNode(
    val item: BrowseItem,
    val depth: Int,
    val parentId: String,
    val reason: String? = null,
    val collapsed: Int = 0,
    val hasChildren: Boolean = false,
)

private fun BrowseItem.parent(rootId: String) = firstText(raw.str("parent_str"), raw.str("parent"), rootId)
    .let { if (it == "0") rootId else it }
private fun BrowseItem.dialog() = firstText(raw.str("dialog_str"), raw.str("dialog"))
    .takeUnless { it.isBlank() || it == "0" }

private fun List<ReplyTreeNode>.subtreeEnd(index: Int): Int {
    val depth = this[index].depth
    var end = index + 1
    while (end < size && this[end].depth > depth) end++
    return end
}

// Keep the complete preorder so expanding an outer fold preserves every inner fold.
class ReplyTree private constructor(private val rootId: String, private val nodes: List<ReplyTreeNode>) {
    internal val rows: List<ReplyTreeNode> = buildList {
        var index = 0
        while (index < nodes.size) {
            val node = nodes[index]
            add(node)
            index = if (node.collapsed == 0) index + 1 else nodes.subtreeEnd(index)
        }
    }

    internal fun toggle(id: String): ReplyTree {
        val index = rows.indexOfFirst { it.item.id == id }
        val node = rows.getOrNull(index) ?: return this
        if (!node.hasChildren) return this
        val count = if (node.collapsed == 0) rows.subtreeEnd(index) - index - 1 else 0
        return ReplyTree(rootId, nodes.map { if (it === node) it.copy(collapsed = count) else it })
    }

    // A nested fold hides the change from every fold above it.
    private fun MutableList<ReplyTreeNode>.childrenChanged(parentIndex: Int, delta: Int) {
        val parent = this[parentIndex]
        val hasChildren = parentIndex < lastIndex && this[parentIndex + 1].depth > parent.depth
        if (hasChildren != parent.hasChildren) this[parentIndex] = parent.copy(hasChildren = hasChildren)
        var ancestorId = parent.item.id
        for (index in parentIndex downTo 0) {
            val node = this[index]
            if (node.item.id != ancestorId) continue
            if (node.collapsed > 0) {
                this[index] = node.copy(collapsed = node.collapsed + delta)
                return
            }
            if (node.depth == 0) return
            ancestorId = node.parentId
        }
    }

    internal fun remove(id: String): ReplyTree {
        val index = nodes.indexOfFirst { it.item.id == id }
        val node = nodes.getOrNull(index) ?: return this
        val next = nodes.toMutableList()
        if (node.hasChildren) {
            next[index] = node.copy(reason = "已删除")
        } else {
            next.removeAt(index)
            if (node.depth > 0) next.childrenChanged(next.indexOfFirst { it.item.id == node.parentId }, -1)
        }
        return ReplyTree(rootId, next)
    }

    internal fun append(item: BrowseItem): ReplyTree {
        if (item.id == rootId || nodes.any { it.item.id == item.id }) return this
        val parentId = item.parent(rootId)
        if (parentId == rootId) return ReplyTree(rootId, nodes + ReplyTreeNode(item, 0, rootId))
        val index = nodes.indexOfFirst { it.item.id == parentId }
        val parent = nodes.getOrNull(index) ?: return this
        val next = nodes.toMutableList()
        next.add(nodes.subtreeEnd(index), ReplyTreeNode(item, parent.depth + 1, parentId))
        next.childrenChanged(index, 1)
        return ReplyTree(rootId, next)
    }

    internal fun replace(item: BrowseItem): ReplyTree {
        val index = nodes.indexOfFirst { it.item.id == item.id }
        if (index < 0) return this
        val next = nodes.toMutableList()
        next[index] = next[index].copy(item = item)
        return ReplyTree(rootId, next)
    }

    internal companion object {
        fun build(rootId: String, data: List<BrowseItem>, removed: List<BrowseItem>, foldDepth: Int): ReplyTree {
            val seen = hashSetOf(rootId)
            val replies = data.filter { seen.add(it.id) }
            val blocked = removed.associateBy { it.id }
            val children = mutableMapOf<String, MutableList<BrowseItem>>()
            val reasons = mutableMapOf<String, String>()
            val dialogs = linkedSetOf<String>()
            val parents = linkedSetOf<String>()

            fun add(item: BrowseItem, reason: String? = null) {
                children.getOrPut(item.parent(rootId)) { mutableListOf() }.add(item)
                if (reason != null) {
                    seen.add(item.id)
                    reasons[item.id] = reason
                }
            }

            for (item in replies) {
                add(item)
                val dialog = item.dialog()
                if (dialog != null && dialog !in seen) {
                    val ancestor = blocked[dialog]
                    if (ancestor == null) dialogs.add(dialog) else add(ancestor, "已屏蔽")
                }
                var parent = item.parent(rootId)
                for (step in 0 until 512) {
                    if (parent in seen) break
                    val ancestor = blocked[parent]
                    if (ancestor == null) {
                        parents.add(parent)
                        break
                    }
                    add(ancestor, "已屏蔽")
                    parent = ancestor.parent(rootId)
                }
            }

            fun synthesize(id: String, anchorToDialog: Boolean) {
                val kids = children[id] ?: return
                val anchor = if (anchorToDialog) kids.firstNotNullOfOrNull { child ->
                    child.dialog()?.takeIf { it != id && it in seen }
                } else null
                val member = kids.mapNotNull { it.mention() }
                    .minWithOrNull(compareBy<Mention> { it.priority }.thenByDescending { it.ctime })?.member
                val raw = buildJsonObject {
                    put("rpid_str", id)
                    put("root_str", rootId)
                    put("parent_str", anchor ?: rootId)
                    put("dialog_str", anchor ?: id)
                    put("ctime", kids.minOf { it.raw.number("ctime") })
                    if (member != null) {
                        put("member", member)
                        member["mid"]?.let { put("mid", it) }
                    }
                }
                add(BrowseParsers.reply(raw, mapOf("root" to rootId)), "已删除")
            }

            // Reserve missing dialogs before anchoring parents, then materialize only those with children.
            seen.addAll(dialogs)
            parents.removeAll(dialogs)
            val deferred = dialogs.filterNot { it in children }
            for (id in dialogs) synthesize(id, false)
            for (id in parents) synthesize(id, true)
            for (id in deferred) synthesize(id, false)

            val order = compareBy<BrowseItem> { it.raw.number("ctime") }
                .thenBy { it.id.toBigIntegerOrNull() }
            val nodes = mutableListOf<ReplyTreeNode>()
            val stack = ArrayDeque<Pair<BrowseItem, Int>>()
            fun pushChildren(id: String, depth: Int) {
                val kids = children[id] ?: return
                kids.sortWith(order)
                for (child in kids.asReversed()) stack.addLast(child to depth)
            }
            val visited = hashSetOf(rootId)
            pushChildren(rootId, 0)
            while (stack.isNotEmpty()) {
                val (item, depth) = stack.removeLast()
                if (!visited.add(item.id)) continue
                nodes.add(ReplyTreeNode(item, depth, item.parent(rootId), reasons[item.id],
                    hasChildren = item.id in children))
                pushChildren(item.id, depth + 1)
            }
            if (foldDepth > 0) nodes.forEachIndexed { index, node ->
                if (node.depth == foldDepth && node.hasChildren) {
                    nodes[index] = node.copy(collapsed = nodes.subtreeEnd(index) - index - 1)
                }
            }
            return ReplyTree(rootId, nodes)
        }
    }
}

private data class Mention(val priority: Int, val ctime: Long, val member: JsonObject)

private fun JsonObject.memberName() = firstText(str("uname"), str("name"))

private fun BrowseItem.mention(): Mention? {
    val parent = (raw["parent_reply_member"] ?: raw["parentReplyMember"]) as? JsonObject ?: return null
    val name = parent.memberName()
    val mid = parent.str("mid")
    val content = raw.obj("content")
    val byName = content.obj("members")
    val members = if (byName.isEmpty()) content.list("members") else byName.values.filterIsInstance<JsonObject>()
    val match = byName[name] as? JsonObject ?: members.firstOrNull { it.memberName() == name }
        ?: members.firstOrNull { mid.isNotBlank() && it.str("mid") == mid }
    val author = raw.obj("member")
    val ctime = raw.number("ctime")
    return when {
        match != null -> Mention(1, ctime, match)
        name.isNotBlank() && name == author.memberName() -> Mention(2, ctime, author)
        else -> Mention(3, ctime, parent)
    }
}
