package com.cloudjex.jexplayer.data.local

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Snapshot persistible de una cola AdHoc.
 *
 * [songIds] conserva el orden original y puede contener IDs que ya no existan
 * en la biblioteca; el filtrado por disponibilidad se hace al materializar la
 * cola con [com.cloudjex.jexplayer.viewmodel.PlaybackQueue.idsFor].
 */
internal data class ActiveQueueSnapshot(
    val queueId: String,
    val songIds: List<String>
) {
    init {
        require(queueId.isNotBlank()) { "queueId no puede estar vacío" }
    }
}

/**
 * Persistencia de un único snapshot de cola activa.
 *
 * Garantías:
 * - La escritura se hace en un temporal y se publica con un rename. En Android
 *   (Linux) el rename sustituye el archivo de forma atómica: un lector ve el
 *   archivo anterior completo o el nuevo completo.
 * - Si la escritura del temporal o el rename fallan, el archivo anterior no se
 *   toca y [save] devuelve `false`.
 * - No se usa una copia directa sobre el archivo definitivo: una copia
 *   interrumpida podría dejar el snapshot corrupto.
 * - El temporal se sincroniza con `fsync` antes del rename. La durabilidad
 *   frente a un corte de energía no es absoluta: no se sincroniza el
 *   directorio, por lo que el rename podría perderse en un fallo extremo del
 *   sistema de archivos.
 * - [save] y [clear] se serializan con un mutex compartido por proceso para
 *   que dos instancias no usen el mismo temporal a la vez. [load] puede
 *   ejecutarse en paralelo: el rename garantiza que lea un archivo completo.
 *
 * Limitación: si el sistema de archivos no permite reemplazar un archivo
 * existente con `File.renameTo`, [save] devuelve `false` y conserva el archivo
 * anterior. En Android esto no ocurre en el almacenamiento privado normal.
 */
internal class ActiveQueueStore(
    private val file: File,
    private val codec: ActiveQueueCodec = ActiveQueueCodec(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {

    suspend fun load(): ActiveQueueSnapshot? = withContext(ioDispatcher) {
        val target = file.absoluteFile
        if (!target.exists()) return@withContext null

        try {
            codec.decode(target.readText())
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            null
        }
    }

    suspend fun save(snapshot: ActiveQueueSnapshot): Boolean = withContext(ioDispatcher) {
        writeMutex.withLock {
            val target = file.absoluteFile
            val parent = target.parentFile ?: return@withLock false
            val temporary = File(parent, "${target.name}.tmp")

            try {
                parent.mkdirs()
                FileOutputStream(temporary).use { output ->
                    output.write(codec.encode(snapshot).toByteArray(Charsets.UTF_8))
                    output.fd.sync()
                }

                if (temporary.renameTo(target)) {
                    return@withLock true
                }

                // El rename es la única publicación del archivo. Si falla, no
                // se copia sobre el destino para no arriesgar el snapshot
                // anterior.
                false
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                false
            } finally {
                temporary.delete()
            }
        }
    }

    suspend fun clear(): Boolean = withContext(ioDispatcher) {
        writeMutex.withLock {
            val target = file.absoluteFile
            val temporary = File(target.parentFile, "${target.name}.tmp")

            try {
                temporary.delete()
                !target.exists() || target.delete()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                false
            }
        }
    }

    companion object {
        private const val FILE_NAME = "active_queue.json"

        /**
         * Compartido por proceso: el temporal tiene un nombre fijo y todas las
         * instancias apuntan al mismo archivo en producción.
         */
        private val writeMutex = Mutex()

        fun from(context: Context): ActiveQueueStore =
            ActiveQueueStore(File(context.applicationContext.filesDir, FILE_NAME))
    }
}
