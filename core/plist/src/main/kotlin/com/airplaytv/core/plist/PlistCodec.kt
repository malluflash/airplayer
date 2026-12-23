package com.airplaytv.core.plist

import com.dd.plist.BinaryPropertyListWriter
import com.dd.plist.NSDictionary
import com.dd.plist.PropertyListParser

/** Thin Kotlin wrapper around dd-plist for the binary property lists AirPlay uses as HTTP/RTSP bodies. */
object PlistCodec {

    fun encodeBinary(values: Map<String, Any>): ByteArray {
        val dict = NSDictionary()
        for ((key, value) in values) {
            dict.put(key, value)
        }
        return BinaryPropertyListWriter.writeToArray(dict)
    }

    fun decode(bytes: ByteArray): Map<String, Any> {
        val dict = PropertyListParser.parse(bytes) as NSDictionary
        return dict.keys.associateWith { key -> dict.get(key)!!.toJavaObject() }
    }

    fun encodeXml(values: Map<String, Any>): String {
        val dict = NSDictionary()
        for ((key, value) in values) {
            dict.put(key, value)
        }
        return dict.toXMLPropertyList()
    }
}
