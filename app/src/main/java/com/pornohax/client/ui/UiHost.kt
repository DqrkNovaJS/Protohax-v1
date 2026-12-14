package com.pornohax.client.ui

/** Lo que la interfaz necesita de la Activity (conexión y cuenta). */
interface UiHost {
    val hasAccount: Boolean
    val connected: Boolean
    fun connect(host: String, port: Int, pkg: String)
    fun disconnect()
    fun login()
    fun logout()
}
