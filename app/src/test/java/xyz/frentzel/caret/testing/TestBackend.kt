package xyz.frentzel.caret.testing

import xyz.frentzel.caret.ssh.port.SshBackend
import xyz.frentzel.caret.ssh.sshj.SshjBackend

/** The backend the live tests run against: the app's own. */
internal val testBackend: SshBackend = SshjBackend
