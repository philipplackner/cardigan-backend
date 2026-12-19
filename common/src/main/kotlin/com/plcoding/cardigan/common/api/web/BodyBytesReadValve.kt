package com.plcoding.cardigan.common.api.web

import org.apache.catalina.connector.Request
import org.apache.catalina.connector.Response
import org.apache.catalina.valves.ValveBase
import org.springframework.boot.tomcat.ConfigurableTomcatWebServerFactory
import org.springframework.boot.web.server.WebServerFactoryCustomizer
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.util.function.LongSupplier

/**
 * Exposes how many body bytes Tomcat has read so far, as a [LongSupplier] in the request attribute
 * [ATTRIBUTE]. The servlet API doesn't tell, and the multipart parser reads past every wrapper.
 */
class BodyBytesReadValve : ValveBase(true) {
    override fun invoke(
        request: Request,
        response: Response,
    ) {
        request.setAttribute(ATTRIBUTE, LongSupplier { request.coyoteRequest.bytesRead })
        next.invoke(request, response)
    }

    companion object {
        const val ATTRIBUTE = "com.plcoding.cardigan.bodyBytesRead"
    }
}

@Configuration(proxyBeanMethods = false)
class BodyBytesReadConfig {
    @Bean
    fun bodyBytesReadCustomizer(): WebServerFactoryCustomizer<ConfigurableTomcatWebServerFactory> =
        WebServerFactoryCustomizer { factory -> factory.addEngineValves(BodyBytesReadValve()) }
}
