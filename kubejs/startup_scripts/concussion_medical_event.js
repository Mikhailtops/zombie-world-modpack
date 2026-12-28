// Forge event subscriptions are registered in startup scripts. Check only the final use tick.
const $ConcussionServerPlayer = Java.loadClass('net.minecraft.server.level.ServerPlayer')

ForgeEvents.onEvent('net.minecraftforge.event.entity.living.LivingEntityUseItemEvent$Tick', event => {
  if (event.duration === 1 && event.entity instanceof $ConcussionServerPlayer &&
      global.checkZombieWorldConcussionTreatment) {
    global.checkZombieWorldConcussionTreatment(event.entity, event.item)
  }
})
