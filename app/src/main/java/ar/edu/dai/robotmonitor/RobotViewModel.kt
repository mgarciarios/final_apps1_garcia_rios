package ar.edu.dai.robotmonitor

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ar.edu.dai.robotmonitor.local.RobotEntity
import ar.edu.dai.robotmonitor.mock.OperatorSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class EstadoConsulta {
    SIN_CONSULTA,
    CARGANDO,
    EXITOSA,
    ERROR
}

enum class EstadoOperacion {
    EN_CURSO,
    ACEPTADA,
    RECHAZADA,
    DESCONOCIDA
}

data class ResultadoOperacion(
    val estado: EstadoOperacion,
    val mensaje: String
)

data class RobotUiState(
    val robots: List<RobotEntity> = emptyList(),
    val localCargado: Boolean = false,
    val estadoConsulta: EstadoConsulta = EstadoConsulta.SIN_CONSULTA,
    val soloCriticos: Boolean = false,
    val busqueda: String = "",
    val operaciones: Map<String, ResultadoOperacion> = emptyMap(),
    val avisoOperacion: String = "",
    val operatorLoading: Boolean = false,
    val operatorMessage: String = "Sin consulta",
    val ahora: Long = System.currentTimeMillis()
) {
    val robotsVisibles: List<RobotEntity>
        get() = robots.filter { robot ->
            val coincideBusqueda =
                robot.name.contains(busqueda, ignoreCase = true) ||
                        robot.id.contains(busqueda, ignoreCase = true)

            val critico =
                robot.status == "ERROR" || robot.battery < 20

            coincideBusqueda && (!soloCriticos || critico)
        }

    val cargando: Boolean
        get() = estadoConsulta == EstadoConsulta.CARGANDO

    val mensajeFlota: String
        get() = when {
            !localCargado ->
                "Cargando información local..."

            estadoConsulta == EstadoConsulta.CARGANDO ->
                if (robots.isEmpty()) {
                    "Cargando flota..."
                } else {
                    "Actualizando flota. Mostrando datos almacenados."
                }

            estadoConsulta == EstadoConsulta.ERROR ->
                if (robots.isEmpty()) {
                    "Error de consulta. No hay datos almacenados."
                } else {
                    "Error de consulta. Mostrando última flota almacenada."
                }

            estadoConsulta == EstadoConsulta.EXITOSA ->
                if (robots.isEmpty()) {
                    "Flota vacía confirmada."
                } else {
                    "Consulta finalizada correctamente."
                }

            else ->
                "Sin consulta realizada."
        }

    fun antiguedad(robot: RobotEntity, tiempo: Long = ahora): Long {
        return (tiempo - robot.updatedAt).coerceAtLeast(0L)
    }

    fun motivoBloqueo(
        robot: RobotEntity,
        tiempo: Long = ahora
    ): String? {
        return when {
            operaciones[robot.id]?.estado == EstadoOperacion.EN_CURSO ->
                "Ya hay una solicitud en curso."

            robot.status != "IDLE" ->
                "El robot no está en estado IDLE."

            robot.battery < 20 ->
                "Batería inferior al 20%."

            antiguedad(robot, tiempo) > 30_000L ->
                "Telemetría vencida: más de 30 segundos."

            else -> null
        }
    }
}

class RobotViewModel(application: Application) :
    AndroidViewModel(application) {

    private val repository = RobotRepository(application)

    private val _uiState = MutableStateFlow(RobotUiState())
    val uiState: StateFlow<RobotUiState> = _uiState.asStateFlow()

    init {
        // Room es la fuente observable de la flota.
        viewModelScope.launch {
            repository.robots.collect { robots ->
                _uiState.update {
                    it.copy(
                        robots = robots,
                        localCargado = true
                    )
                }
            }
        }

        // Actualizar la antiguedad sin consultar nuevamente Retrofit.
        viewModelScope.launch {
            while (true) {
                delay(1000L)

                _uiState.update {
                    it.copy(ahora = System.currentTimeMillis())
                }
            }
        }

        // Una carga inicial por instancia del ViewModel.
        actualizar()
    }

    fun actualizar() {
        if (_uiState.value.cargando) return

        _uiState.update {
            it.copy(estadoConsulta = EstadoConsulta.CARGANDO)
        }

        viewModelScope.launch {
            try {
                repository.actualizarRobots()

                _uiState.update {
                    it.copy(
                        estadoConsulta = EstadoConsulta.EXITOSA,
                        ahora = System.currentTimeMillis()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(estadoConsulta = EstadoConsulta.ERROR)
                }
            }
        }
    }

    fun cambiarFiltro(soloCriticos: Boolean) {
        _uiState.update {
            it.copy(soloCriticos = soloCriticos)
        }
    }

    fun cambiarBusqueda(busqueda: String) {
        _uiState.update {
            it.copy(busqueda = busqueda)
        }
    }

    fun solicitarOperacion(id: String) {
        val estadoActual = _uiState.value
        val robot = estadoActual.robots.find { it.id == id }

        if (robot == null) {
            _uiState.update {
                it.copy(
                    avisoOperacion = "El robot $id ya no está disponible."
                )
            }
            return
        }

        // Validar nuevamente al procesar la accion.
        val motivo = estadoActual.motivoBloqueo(
            robot,
            System.currentTimeMillis()
        )

        if (motivo != null) {
            _uiState.update {
                it.copy(avisoOperacion = "$id: $motivo")
            }
            return
        }

        // Marcar en curso antes de lanzar la corrutina.
        _uiState.update {
            it.copy(
                avisoOperacion = "",
                operaciones = it.operaciones + (
                        id to ResultadoOperacion(
                            EstadoOperacion.EN_CURSO,
                            "Solicitud en curso..."
                        )
                        )
            )
        }

        viewModelScope.launch {
            try {
                val respuesta = repository.solicitarOperacion(id)

                val resultado = if (respuesta.accepted) {
                    ResultadoOperacion(
                        EstadoOperacion.ACEPTADA,
                        "${respuesta.detail}. No confirma ejecución física."
                    )
                } else {
                    ResultadoOperacion(
                        EstadoOperacion.RECHAZADA,
                        respuesta.detail
                    )
                }

                guardarResultado(id, resultado)

            } catch (e: CancellationException) {
                throw e

            } catch (e: Exception) {
                guardarResultado(
                    id,
                    ResultadoOperacion(
                        EstadoOperacion.DESCONOCIDA,
                        "Resultado desconocido por falla de comunicación."
                    )
                )
            }
        }
    }

    private fun guardarResultado(
        id: String,
        resultado: ResultadoOperacion
    ) {
        _uiState.update {
            it.copy(
                operaciones = it.operaciones + (id to resultado)
            )
        }
    }

    fun consultarOperador() {
        if (_uiState.value.operatorLoading) return

        _uiState.update {
            it.copy(
                operatorLoading = true,
                operatorMessage = "Consultando operador..."
            )
        }

        viewModelScope.launch {
            try {
                val resultado = repository.consultarOperador()

                val origen = if (resultado.origen == OperatorSource.PUBLIC) {
                    "HTTPS público"
                } else {
                    "Mock local"
                }

                val ficha = resultado.ficha

                _uiState.update {
                    it.copy(
                        operatorMessage =
                            "$origen: ${ficha.name} (${ficha.username})"
                    )
                }

            } catch (e: CancellationException) {
                throw e

            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        operatorMessage = "No se pudo consultar el operador."
                    )
                }

            } finally {
                _uiState.update {
                    it.copy(operatorLoading = false)
                }
            }
        }
    }
}
