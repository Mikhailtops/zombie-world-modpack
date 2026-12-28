//Script created by MC7 / Adversepond, modified by Onmod

// Last modified 10/18/2025, Pond.

// Modification policy: please comment "ADDITION: [Description]" next to all changes you made when you recieved the file. 
// Please remove all such "ADDITION: [D]" messages you inherit.
// Ignore the above if you are not Pond or OnMod. If you must edit this file, please report changes to both of us in a thread.

global.bannedItems = [

// ADDITIONS


// removing flesh items


// removing random things that I don't know how to categorize


// removing spawn eggs

 
// removing pure lavendite gear

// removing lavendite enhanced gear

// removing bone gear

// removing rotten bone gear

  // removing grim gear and gem

  //removing alexs mobs stuff
  "alexsmobs:transmutation_table",
  "alexsmobs:shattered_dimensional_carver",
  "alexsmobs:dimensional_carver",
  "alexsmobs:shield_of_the_deep",
  "alexsmobs:stink_ray",
  "alexsmobs:tendon_whip", 
  "alexmobs:elastic_tendon", 
  "alexmobs:dropbear_claw", 


]
ServerEvents.tags('item', event => {
  global.bannedItems.forEach(bannedItem => {
    // hide from recipe viewers
    event.add('c:hidden_from_recipe_viewers', bannedItem)
  })
})

global.itemAsInputRecipeBlacklist = [
  "create_netherless:netherite_fragment"
];
global.recipeBlacklist = [
  "immersive_weathering:iron_ingot_from_clean_block",
  "immersive_weathering:iron_ingot_from_clean_block_blasting",
  "immersive_weathering:iron_ingot_from_exposed_block",
  "immersive_weathering:iron_ingot_from_exposed_block_blasting",
  "immersive_weathering:iron_ingot_from_rusted_block",
  "immersive_weathering:iron_ingot_from_rusted_block_blasting",
  "immersive_weathering:iron_ingot_from_weathered_block",
  "immersive_weathering:iron_ingot_from_weathered_block_blasting",
  "minecraft:gunpowder",
  "marbledsfirstaid:curative_pills",
  "create:splashing/gravel", //recipe for infinite iron
  "create:splashing/red_sand", //recipe for infinite gold
  "create_netherless:ender_pearl_by_haunting" // ADDITION: resolves an item on OnMod's ToDoist
];

ServerEvents.recipes(event => {
  console.log(global.recipeBlacklist) // not relevant to the code immediately below
  global.bannedItems.forEach(element => {
    event.remove({ output: element })  //removes recipes that create the element (banned items)
  }
  );
  global.itemAsInputRecipeBlacklist.forEach(element => {
    event.remove({ input: element }) //removes recipes in which the element is used as an ingredient of the created item
  }
  );
  global.recipeBlacklist.forEach(element => {
    event.remove(element); //removes recipes specified in recipeBlacklist
  }
  );

  // Removes gunpowder recipes from tacz and the deep void
  event.remove({id: 'tacz:gunpowder'});

  //Script written by MC7 / AdversePond
 event.shaped(
  Item.of('kubejs:sweet_berry_crate', 1),
  [
    'AAA',
    'AAA', 
    'AAA'
  ],
  {
    A: 'minecraft:sweet_berries',
  }
)

event.shaped(
  Item.of('minecraft:sweet_berries', 9),
  [
    'A',
  ],
{
    A: 'kubejs:sweet_berry_crate',
}
)

 //Script written by Onmod, adapted from MC7 / AdversePond
 event.shaped(
  Item.of('kubejs:gunpowder_barrel', 1),
  [
    'AAA',
    'AAA', 
    'AAA'
  ],
  {
    A: 'minecraft:gunpowder',
  }
)

event.shaped(
  Item.of('minecraft:gunpowder', 9),
  [
    'A',
  ],
{
    A: 'kubejs:gunpowder_barrel',
}
)
  
  
  /*
  // NOTE: UNUSED CODE (FOR REFERENCE ONLY, DO NOT ENABLE)

  event.remove('create_netherless:netherite_fragment_by_crushing') //deletion & recreation of create mod blackstone crushing recipe to remove netherite fragment
  event.custom({
    "type": "create:crushing",
    "ingredients": [
      {
        "item": "minecraft:blackstone"
      }
    ],
    "results": [
      {
        "item": "coal",
        "count": 1,
        "chance": 0.5
      }
    ],
    "processingTime": 250
  })


//replaces k turret titanium ingot with mcore titanium ingot in certain recipes unnaccounted for by previous code.   
event.replaceInput({id:'k_turrets:gauss_bullet'},'k_turrets:titanium_ingot','minecraft:obsidian'); //making gause bullets require mcore titanium would be absurdly expensive.
event.replaceInput({id:'k_turrets:reloader'},'k_turrets:titanium_ingot','mcore:titanium_ingot');
event.replaceInput({id:'k_turrets:wrench'},'k_turrets:titanium_ingot','mcore:titanium_ingot');

//K turrets removed
 ServerEvents.tags('item',event=>{
    //removes k_turret's titanium ingot from the titanium tags for the purpose of removing it from recipes that use any titanium. this is needed because simply doing "event.remove({input: k_turret:titanium_ingot})" would unfortunately delete the entirety of any recipe that includes it
    event.remove('forge:ingots/titanium','k_turrets:titanium_ingot')
    event.remove('forge:titanium','k_turrets:titanium_ingot')
})


IN-PROGRESS CODE FOR LOGGING THE LOCATION OF PVP DEATHS. CURRENTLY WOULD JUST LOG TO CONSOLE, OPTIMALLY WE WANT THE RESULTS PRINTED IN A WAY THAT MAKES THEM SHOW UP IN #server-logs CHANNEL. WOULD ALSO PUT IN A SEPERATE SCRIPT FILE AS WELL SINCE ITS NOT RECIPE RELATED
EntityEvents.death('minecraft:player',e=>{
  let killerName = e.source.getPlayer().username;
  let victimName = e.getEntity().username;

  let killerX = e.source.getPlayer().x;
  let killerY = e.source.getPlayer().y;
  let killerZ = e.source.getPlayer().z;
  let victimX = e.getEntity().x;
  let victimY = e.getEntity().y;
  let victimZ = e.getEntity().z;

  let killerPos = killerX + " " + killerY + " " + killerZ;
  let victimPos = victimX + " " + victimY + " " + victimZ;
  console.log("[KILLLOG: Killer] " + killerName + ": " + killerPos);
  console.log("[KILLLOG: Victim] " + victimName + ": " + victimPos);
})

//===SPECIAL CASES====//

  //K turrets removed
  //event.remove([{ type: 'minecraft:smelting', output: 'k_turrets:titanium_ingot' }, { type: 'minecraft:blasting', output: 'k_turrets:titanium_ingot' }])

*/

})

//For all code related to k_turret titanium in this script: even though the ore is disabled from generation if disabledOres.js is running, it still needs to be removed from JEI menus as well to prevent confusion among new players
