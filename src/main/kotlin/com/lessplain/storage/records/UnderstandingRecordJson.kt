package com.lessplain.storage.records

import com.google.gson.Gson
import com.lessplain.model.UnderstandingRecord
import com.lessplain.model.graph.GraphCluster

/** 一次反序列化，省去整张图和所有源码的中间 JSON 树。缺省分组与空分组同义。 */
internal fun Gson.readUnderstandingRecord(json: String): UnderstandingRecord {
    val record = fromJson(json, UnderstandingRecord::class.java)
    val groups: List<GraphCluster>? = record.graph.clusters
    return if (groups != null) record else record.copy(graph = record.graph.copy(clusters = emptyList()))
}
