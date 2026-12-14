package com.pornohax.client.relay.address

import java.net.InetSocketAddress

data class PornoHaxAddress(val hostName: String, val port: Int)

inline val PornoHaxAddress.inetSocketAddress
    get() = InetSocketAddress(hostName, port)

inline val InetSocketAddress.pornohaxAddress
    get() = PornoHaxAddress(hostName, port)
