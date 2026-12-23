package io.github.tavca.betterframe.sources

import kotlinx.serialization.json.JsonPrimitive

// Made-up answers in the shape Google Photos uses for shared albums.

fun googleItem(name: String, takenAt: Long = 1_700_000_000_000, video: Boolean = false, base: String = "https://lh3.googleusercontent.com/pw/"): String {
    val extras = if (video) """{"15":1,"76647426":[1]}""" else """{"15":1}"""
    return """["AF1Qip_$name",["$base$name",800,600,null,null,null,null,null,[null,null,1],[8]],$takenAt,"x",1,1700000500000,["y"],[[1]],1,$extras]"""
}

private fun data(items: List<String>, next: String, total: Int, title: String): String {
    val album = (listOf("\"AF1QipAlbum\"", JsonPrimitive(title).toString()) + List(19) { "null" } + "$total").joinToString(",", "[", "]")
    return "[null,${items.joinToString(",", "[", "]")},\"$next\",$album,null,0]"
}

fun googleAnswer(items: List<String>, next: String, total: Int, title: String = "Made-up album"): String =
    ")]}'\n\n[[\"wrb.fr\",\"snAcKc\",${JsonPrimitive(data(items, next, total, title))},null,null,null,\"generic\"],[\"di\",20]]"

fun googlePage(items: List<String>, next: String, total: Int, title: String = "Made-up album"): String =
    "<html><script nonce=\"x\">AF_initDataCallback({key: 'ds:0', hash: '1', data:[], sideChannel: {}});</script>" +
        "<script nonce=\"x\">AF_initDataCallback({key: 'ds:1', hash: '2', data:${data(items, next, total, title)}, sideChannel: {}});</script></html>"
