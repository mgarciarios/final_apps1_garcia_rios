package ar.edu.dai.robotmonitor

import android.content.Context
import androidx.room.withTransaction
import ar.edu.dai.robotmonitor.local.RobotDatabase
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.mock.MockSettings
import ar.edu.dai.robotmonitor.mock.OperatorSource
import ar.edu.dai.robotmonitor.remote.ApiClient
import ar.edu.dai.robotmonitor.remote.OperationReply
import ar.edu.dai.robotmonitor.remote.OperatorDto
import kotlinx.coroutines.flow.Flow

data class OperadorConsultado(
    val ficha: OperatorDto,
    val origen: OperatorSource
)

class RobotRepository(context: Context) {

    private val database = RobotDatabase.get(context)
    private val dao = database.robotDao()

    private val settings = MockSettings(context.applicationContext)
    private val client = ApiClient(settings)

    val robots: Flow<List<RobotEntity>> = dao.observarTodos()

    suspend fun actualizarRobots() {
        val respuesta = client.api.obtenerRobots()

        // Validar antes de modificar la base de datos.
        require(respuesta.map { it.id }.distinct().size == respuesta.size)

        val entidades = respuesta.map { robot ->
            require(robot.id.isNotBlank())
            require(robot.battery in 0..100)
            require(robot.status in setOf("IDLE", "WORKING", "ERROR"))
            require(robot.updatedAt > 0L)

            RobotEntity(
                id = robot.id,
                name = robot.name,
                sector = robot.sector,
                battery = robot.battery,
                status = robot.status,
                updatedAt = robot.updatedAt
            )
        }

        // Reemplazo atomico de la flota completa.
        database.withTransaction {
            dao.eliminarTodos()

            if (entidades.isNotEmpty()) {
                dao.insertarTodos(entidades)
            }
        }
    }

    suspend fun solicitarOperacion(id: String): OperationReply {
        return client.api.solicitarOperacion(id)
    }

    suspend fun consultarOperador(): OperadorConsultado {
        val origen = client.operatorSource()

        val api = if (origen == OperatorSource.PUBLIC) {
            client.publicOperator
        } else {
            client.mockOperator
        }

        val ficha = api.consultarOperador()

        return OperadorConsultado(ficha, origen)
    }
}