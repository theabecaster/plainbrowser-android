package com.plainbrowser.spike.server

import java.io.File

/** `server <folder with index.json>...`: prints the port that the driver speaks to, then serves until its standard input ends, so it never outlives its caller. */
fun main(folders: Array<String>) {
    CountingServer(Pages(folders.map(::File))).use { server ->
        println("port ${server.port}")
        System.`in`.readAllBytes()
    }
}
