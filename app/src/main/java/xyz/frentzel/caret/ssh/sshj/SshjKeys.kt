package xyz.frentzel.caret.ssh.sshj

import net.schmizz.sshj.common.Buffer
import xyz.frentzel.caret.ssh.wire.SshPublicKey
import java.security.PublicKey

/**
 * A key sshj produced (a host key, a decoded private key's public half), as Caret's own
 * [SshPublicKey]. sshj's key classes include types plain JCA lacks (security keys, certificates), so
 * its own encoder writes the blob; everything after that is Caret's code.
 */
internal fun sshjPublicKey(key: PublicKey): SshPublicKey =
    SshPublicKey.fromBlob(Buffer.PlainBuffer().putPublicKey(key).compactData)
