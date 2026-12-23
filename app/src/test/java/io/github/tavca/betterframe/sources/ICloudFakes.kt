package io.github.tavca.betterframe.sources

// Made-up answers in the shape Apple uses for its newer shared albums.

fun cloudAccess(title: String, server: String = "https://p48-ckdatabasews.icloud.com:443"): String =
    """{"results":[{"zoneID":{"zoneName":"Z"},"share":{"fields":{"cloudkit.title":{"value":"$title","type":"STRING"}}},""" +
        """"anonymousPublicAccess":{"token":"T+1","tokenTTL":1200000,"databasePartition":"$server"}}]}"""

fun cloudFile(name: String, edge: Int, file: String, type: String = "public.jpeg"): String =
    """"${name}Res":{"value":{"downloadURL":"https://files.icloud-content.com/$file/${'$'}{f}","size":5}},"${name}Width":{"value":$edge},""" +
        """"${name}Height":{"value":${edge / 2}},"${name}FileType":{"value":"$type"},"${name}Fingerprint":{"value":"fp-$file"}"""

/** An entry: the asset, and the master it refers to, separated by a comma and a new line. */
fun cloudItem(
    name: String, type: String, files: List<String>, edits: List<String> = emptyList(),
    date: Long = 1_700_000_000_000, oldId: String? = null, hidden: Boolean = false,
): String {
    val asset = listOf(""""masterRef":{"value":{"recordName":"M-$name"}},"assetDate":{"value":$date},"isHidden":{"value":${if (hidden) 1 else 0}}""") + edits
    val master = listOf(""""itemType":{"value":"$type"},"originatingFingerprint":{"value":"${oldId?.let { "$it#Z" } ?: "abc"}"}""") + files
    return """{"recordType":"CPLAsset","recordName":"A-$name","fields":{${asset.joinToString(",")}}}""" + ",\n" +
        """{"recordType":"CPLMaster","recordName":"M-$name","fields":{${master.joinToString(",")}}}"""
}

fun cloudPage(items: List<String>): String = items.joinToString(",", """{"records":[""", "]}")
