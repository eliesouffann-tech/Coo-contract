package com.nova.ai.email

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EmailRepository @Inject constructor(val gmail: GmailClient, val outlook: OutlookClient) {
    fun client(a: EmailAccount): EmailClient = if (a == EmailAccount.GMAIL) gmail else outlook

    suspend fun connectedClients(): List<EmailClient> = listOf(gmail, outlook).filter { runCatching { it.isConnected() }.getOrDefault(false) }

    /** Merges results from every connected account, newest first. */
    suspend fun search(query: String?, max: Int): List<EmailSummary> {
        val clients = connectedClients()
        if (clients.isEmpty()) throw EmailAuthRequired(EmailAccount.GMAIL, "No email account connected")
        return clients.flatMap { c -> runCatching { c.search(query, max) }.getOrDefault(emptyList()) }.sortedByDescending { it.dateMs }.take(max)
    }
}
