package com.example.ts3poc

import android.app.AlertDialog
import android.content.Context
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast

object ServerDialogHelper {

    fun showServerListDialog(
        context: Context,
        storage: ServerStorage,
        onServerSelected: (ServerProfile) -> Unit
    ) {
        val servers = storage.getServers()
        val names = servers.map { "${it.name} (${it.host}:${it.port})" }.toTypedArray()

        AlertDialog.Builder(context)
            .setTitle("Daftar Server TS3")
            .setItems(names) { _, which ->
                val chosen = servers[which]
                storage.setSelectedServerId(chosen.id)
                onServerSelected(chosen)
            }
            .setPositiveButton("+ Tambah Server") { _, _ ->
                showAddOrEditDialog(context, storage, null) {
                    showServerListDialog(context, storage, onServerSelected)
                }
            }
            .setNeutralButton("Edit / Hapus") { _, _ ->
                if (servers.isEmpty()) {
                    Toast.makeText(context, "Belum ada server tersimpan", Toast.LENGTH_SHORT).show()
                } else {
                    showManageActionDialog(context, storage, servers, onServerSelected)
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun showManageActionDialog(
        context: Context,
        storage: ServerStorage,
        servers: List<ServerProfile>,
        onServerSelected: (ServerProfile) -> Unit
    ) {
        val names = servers.map { it.name }.toTypedArray()
        AlertDialog.Builder(context)
            .setTitle("Pilih Server untuk Edit / Hapus")
            .setItems(names) { _, which ->
                val target = servers[which]
                AlertDialog.Builder(context)
                    .setTitle(target.name)
                    .setItems(arrayOf("Edit Server", "Hapus Server")) { _, action ->
                        if (action == 0) {
                            showAddOrEditDialog(context, storage, target) {
                                showServerListDialog(context, storage, onServerSelected)
                            }
                        } else {
                            storage.deleteServer(target.id)
                            Toast.makeText(context, "Server dihapus", Toast.LENGTH_SHORT).show()
                        }
                    }.show()
            }.show()
    }

    fun showAddOrEditDialog(
        context: Context,
        storage: ServerStorage,
        existing: ServerProfile?,
        onSaved: () -> Unit
    ) {
        val layout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }

        val edtName = EditText(context).apply { hint = "Nama Server (misal: Komunitas Radio)"; setText(existing?.name ?: "") }
        val edtHost = EditText(context).apply { hint = "Alamat IP / Domain TS3"; setText(existing?.host ?: "") }
        val edtPort = EditText(context).apply { hint = "Port (Default: 9987)"; setText((existing?.port ?: 9987).toString()) }
        val edtNick = EditText(context).apply { hint = "Nickname / Callsign Anda"; setText(existing?.nickname ?: "") }
        val edtPass = EditText(context).apply { hint = "Password Server (Opsional)"; setText(existing?.serverPassword ?: "") }

        layout.addView(edtName)
        layout.addView(edtHost)
        layout.addView(edtPort)
        layout.addView(edtNick)
        layout.addView(edtPass)

        AlertDialog.Builder(context)
            .setTitle(if (existing == null) "Tambah Server TS3" else "Edit Server TS3")
            .setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val host = edtHost.text.toString().trim()
                val nick = edtNick.text.toString().trim()
                if (host.isEmpty() || nick.isEmpty()) {
                    Toast.makeText(context, "Alamat Server dan Callsign wajib diisi!", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val profile = ServerProfile(
                    id = existing?.id ?: java.util.UUID.randomUUID().toString(),
                    name = edtName.text.toString().ifEmpty { host },
                    host = host,
                    port = edtPort.text.toString().toIntOrNull() ?: 9987,
                    nickname = nick,
                    serverPassword = edtPass.text.toString()
                )
                storage.addOrUpdateServer(profile)
                Toast.makeText(context, "Server disimpan", Toast.LENGTH_SHORT).show()
                onSaved()
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
