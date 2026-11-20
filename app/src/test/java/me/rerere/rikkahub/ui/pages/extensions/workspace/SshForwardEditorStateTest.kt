package me.rerere.rikkahub.ui.pages.extensions.workspace

import me.rerere.workspace.ssh.SshForwardRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SshForwardEditorStateTest {

    private val existing = listOf(
        SshForwardRule(id = "a", localPort = 8080, remotePort = 8080),
        SshForwardRule(id = "b", localPort = 9090, remotePort = 11434),
    )

    @Test
    fun `valid editor has no error`() {
        val editor = SshForwardEditorState(localPort = "1234", remotePort = "5678")
        assertNull(editor.validate(existing))
    }

    @Test
    fun `empty port is rejected`() {
        val editor = SshForwardEditorState(localPort = "", remotePort = "80")
        assertEquals(SshForwardEditorError.InvalidPort, editor.validate(existing))
    }

    @Test
    fun `out of range port is rejected`() {
        assertEquals(
            SshForwardEditorError.InvalidPort,
            SshForwardEditorState(localPort = "70000", remotePort = "80").validate(existing),
        )
        assertEquals(
            SshForwardEditorError.InvalidPort,
            SshForwardEditorState(localPort = "8080", remotePort = "0").validate(existing),
        )
    }

    @Test
    fun `blank remote host is rejected`() {
        val editor = SshForwardEditorState(localPort = "1234", remoteHost = "  ", remotePort = "80")
        assertEquals(SshForwardEditorError.InvalidHost, editor.validate(existing))
    }

    @Test
    fun `duplicate local port is rejected`() {
        val editor = SshForwardEditorState(localPort = "8080", remotePort = "80")
        assertEquals(SshForwardEditorError.DuplicateLocalPort, editor.validate(existing))
    }

    @Test
    fun `editing an existing rule keeps its own local port`() {
        val editor = SshForwardEditorState.from(existing.first())
        assertNull(editor.validate(existing))
    }

    @Test
    fun `editing a rule onto another rules port is rejected`() {
        val editor = SshForwardEditorState.from(existing.first()).copy(localPort = "9090")
        assertEquals(SshForwardEditorError.DuplicateLocalPort, editor.validate(existing))
    }

    @Test
    fun `toRule keeps the edited id so the rule is replaced in place`() {
        val editor = SshForwardEditorState.from(existing.first()).copy(remotePort = "8111")
        val rule = editor.toRule()
        assertEquals("a", rule.id)
        assertEquals(8080, rule.localPort)
        assertEquals(8111, rule.remotePort)
    }

    @Test
    fun `toRule generates an id for a new rule and trims the host`() {
        val editor = SshForwardEditorState(
            localPort = "1234",
            remoteHost = "  10.0.0.2  ",
            remotePort = "80",
        )
        val rule = editor.toRule()
        assertNotNull(rule.id)
        assertEquals("10.0.0.2", rule.remoteHost)
        assertEquals("127.0.0.1:1234 -> 10.0.0.2:80", rule.toString())
    }

    @Test
    fun `loopback rule listens on localhost only`() {
        val rule = SshForwardRule(id = "x", localPort = 8080, remotePort = 80)
        assertEquals("127.0.0.1", rule.listenAddress)
        assertEquals("127.0.0.1:8080", rule.localEndpoint)
    }

    @Test
    fun `shared rule listens on all interfaces`() {
        val rule = SshForwardRule(
            id = "x",
            localPort = 8080,
            remotePort = 80,
            localhostOnly = false,
        )
        assertEquals("0.0.0.0", rule.listenAddress)
        assertEquals("0.0.0.0:8080", rule.localEndpoint)
    }
}
