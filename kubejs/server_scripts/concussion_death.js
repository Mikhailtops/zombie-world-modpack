const concussionTag = 'zombie_world:concussion'
const concussionMedicalItems = new Set([
  'marbledsfirstaid:bandages',
  'marbledsfirstaid:bandaid',
  'marbledsfirstaid:bandaid_box',
  'marbledsfirstaid:first_aid_kit',
  'marbledsfirstaid:medkit',
  'marbledsfirstaid:medical_bag'
])

const $ConcussionEffectInstance = Java.loadClass('net.minecraft.world.effect.MobEffectInstance')
const $ConcussionMobEffects = Java.loadClass('net.minecraft.world.effect.MobEffects')
const $ConcussionCompoundTag = Java.loadClass('net.minecraft.nbt.CompoundTag')
const $ConcussionGameRules = Java.loadClass('net.minecraft.world.level.GameRules')
const $FirstAidVariables = Java.loadClass('net.marblednull.marbledsfirstaid.util.VariableUtils')
const $FirstAidEntities = Java.loadClass('net.marblednull.marbledsfirstaid.util.EntityUtils')
const concussionEffects = [$ConcussionMobEffects.WEAKNESS, $ConcussionMobEffects.MOVEMENT_SLOWDOWN]

ServerEvents.loaded(event => {
  const server = event.server
  if (!server.gameRules.getBoolean($ConcussionGameRules.RULE_KEEPINVENTORY)) {
    server.gameRules.set('keepInventory', 'true')
  }
})

PlayerEvents.respawned(event => {
  if (event.keepData) return // Returning through the End exit portal.

  const player = event.player
  player.persistentData.putBoolean(concussionTag, true)
  concussionEffects.forEach(type => {
    // Ambient, icon visible, no particles. This marks the concussion entry in the effect stack.
    player.addEffect(new $ConcussionEffectInstance(type, 7200, 0, true, false, true))
  })
  player.potionEffects.add($ConcussionMobEffects.CONFUSION, 100, 0)
  player.tell(Text.red('[Контузия] ').append(Text.darkGray('Вы потеряли сознание. Экипировка сохранена, отдохните или используйте аптечку.')))
})

function clearConcussion(player) {
  if (!player.persistentData.getBoolean(concussionTag)) return
  player.persistentData.remove(concussionTag)

  concussionEffects.forEach(type => {
    const active = player.getEffect(type)
    if (!active) return

    // A stronger effect can temporarily hide the concussion. Keep any other entries in the stack.
    let root = active.save(new $ConcussionCompoundTag())
    let parent = null
    let entry = root
    while (entry) {
      const hidden = entry.contains('HiddenEffect') ? entry.getCompound('HiddenEffect') : null
      if (entry.getByte('Amplifier') === 0 && entry.getBoolean('Ambient') &&
          !entry.getBoolean('ShowParticles') && entry.getBoolean('ShowIcon')) {
        if (!parent) root = hidden
        else if (hidden) parent.put('HiddenEffect', hidden)
        else parent.remove('HiddenEffect')

        player.removeEffect(type)
        if (root) player.addEffect($ConcussionEffectInstance.load(root))
        break
      }
      parent = entry
      entry = hidden
    }
  })
}

PlayerEvents.tick(event => {
  const player = event.player
  if (!player.isSleeping() || !player.persistentData.getBoolean(concussionTag)) return
  const bedPos = player.getSleepingPos()
  if (bedPos.isPresent() && player.level.getBlock(bedPos.get()).hasTag('minecraft:beds')) {
    clearConcussion(player)
  }
})

global.checkZombieWorldConcussionTreatment = (medic, stack) => {
  if (!concussionMedicalItems.has(String(stack.id)) || !$FirstAidVariables.isUsingFirstAidItem(medic)) return

  const target = String($FirstAidVariables.getEntityTargetUUID(medic))
  const patient = !target ? medic : $FirstAidEntities.getEntityByUUID(medic.level, target)
  if (!patient || !patient.isPlayer() || !patient.persistentData.getBoolean(concussionTag)) return

  // Medical Remedies increments ITEM_USED only after successful self-treatment or treatment of the target.
  const item = stack.getItem()
  const uses = medic.stats.getItemsUsed(item)
  medic.server.scheduleInTicks(1, () => {
    if (medic.stats.getItemsUsed(item) > uses && patient.isAlive()) clearConcussion(patient)
  })
}
