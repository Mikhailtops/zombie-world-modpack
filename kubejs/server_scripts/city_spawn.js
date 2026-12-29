const CITY_DIM = 'zombieworld:city'
const CITY_SPAWN_X = 117
const CITY_SPAWN_Y = 81
const CITY_SPAWN_Z = 237
const CITY_SPAWN_FLAG = 'zw_city_spawned'

function sendToCitySpawn(server, player) {
  const name = String(player.username)
  server.runCommandSilent(
    'execute in ' + CITY_DIM + ' run tp ' + name + ' ' +
    CITY_SPAWN_X + ' ' + CITY_SPAWN_Y + ' ' + CITY_SPAWN_Z
  )
}

function hasBedRespawn(player) {
  try {
    return player.getRespawnPosition() != null
  } catch (e) {
    return false
  }
}

PlayerEvents.loggedIn(event => {
  const player = event.player
  if (player.persistentData.getBoolean(CITY_SPAWN_FLAG)) return

  player.persistentData.putBoolean(CITY_SPAWN_FLAG, true)
  if (!hasBedRespawn(player)) {
    sendToCitySpawn(event.server, player)
    player.tell(
      Text.gold('[Zombie World] ')
        .append(Text.gray('Вы прибыли в город. Поставьте кровать на базе, чтобы закрепить точку возрождения.'))
    )
  }
})

PlayerEvents.respawned(event => {
  if (event.keepData) return
  const player = event.player
  if (!hasBedRespawn(player)) {
    sendToCitySpawn(event.server, player)
  }
})
