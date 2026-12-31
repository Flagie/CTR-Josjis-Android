#include <common.h>

#include "ctrds.h"

enum UIWeaponConstants
{
	UI_WEAPON_ITEM_TURBO = HELD_ITEM_TURBO,
	UI_WEAPON_ITEM_BOMB = HELD_ITEM_BOMB_1X,
	UI_WEAPON_ITEM_TNT = HELD_ITEM_TNT,
	UI_WEAPON_ITEM_POTION = HELD_ITEM_POTION,
	UI_WEAPON_ITEM_SPRING = HELD_ITEM_SPRING,
	UI_WEAPON_ITEM_SHIELD = HELD_ITEM_SHIELD,
	UI_WEAPON_ITEM_MASK = HELD_ITEM_MASK,
	UI_WEAPON_ITEM_CLOCK = HELD_ITEM_CLOCK,
	UI_WEAPON_ITEM_WARPBALL = HELD_ITEM_WARPBALL,
	UI_WEAPON_ITEM_NONE = HELD_ITEM_NONE,
	UI_WEAPON_ITEM_ROULETTE = HELD_ITEM_ROULETTE,
	UI_WEAPON_ICON_BASE = 5,
	UI_WEAPON_JUICED_ICON_BASE = 0x11,
	UI_WEAPON_MASK_GOOD_CHARACTER_BITS = 0xc9,
	UI_WEAPON_MASK_UKA_ICON = 0x32,
	UI_WEAPON_ROULETTE_RACING_COUNT = 0xc,
	UI_WEAPON_ROULETTE_BATTLE_COUNT = 0xe,
	UI_WEAPON_QUANTITY_FONT = 2,
	UI_WEAPON_QUANTITY_FLAGS = 4,
	UI_WEAPON_ROULETTE_LERP_FRAMES = 5,
	UI_WEAPON_BG_SHINE_THETA_STEP = 0x100,
	UI_WEAPON_BG_SHINE_SCALE_MUL = 0xd000,
	UI_WEAPON_BG_SHINE_SCALE_SHIFT = 0x10,
	UI_WEAPON_BG_SHINE_ICON_INDEX = 0x31,
	UI_WEAPON_BG_SHINE_COUNT = 2,
	UI_WEAPON_BG_SHINE_TRANSPARENCY_BASE = 2,
};

CTR_STATIC_ASSERT(UI_WEAPON_ITEM_TURBO == 0);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_BOMB == 1);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_TNT == 3);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_POTION == 4);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_SPRING == 5);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_SHIELD == 6);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_MASK == 7);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_CLOCK == 8);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_WARPBALL == 9);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_NONE == 0xf);
CTR_STATIC_ASSERT(UI_WEAPON_ITEM_ROULETTE == 0x10);
CTR_STATIC_ASSERT(UI_WEAPON_ICON_BASE == 5);
CTR_STATIC_ASSERT(UI_WEAPON_JUICED_ICON_BASE == 0x11);
CTR_STATIC_ASSERT(UI_WEAPON_MASK_GOOD_CHARACTER_BITS == 0xc9);
CTR_STATIC_ASSERT(UI_WEAPON_MASK_UKA_ICON == 0x32);
CTR_STATIC_ASSERT(UI_WEAPON_ROULETTE_RACING_COUNT == 0xc);
CTR_STATIC_ASSERT(UI_WEAPON_ROULETTE_BATTLE_COUNT == 0xe);
CTR_STATIC_ASSERT(UI_WEAPON_QUANTITY_FONT == 2);
CTR_STATIC_ASSERT(UI_WEAPON_QUANTITY_FLAGS == 4);
CTR_STATIC_ASSERT(UI_WEAPON_ROULETTE_LERP_FRAMES == 5);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_THETA_STEP == 0x100);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_SCALE_MUL == 0xd000);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_SCALE_SHIFT == 0x10);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_ICON_INDEX == 0x31);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_COUNT == 2);
CTR_STATIC_ASSERT(UI_WEAPON_BG_SHINE_TRANSPARENCY_BASE == 2);

static const u32 UI_WEAPON_BG_SHINE_COLOR = 0xff0000u;

// NOTE(aalhendi): ASM-verified NTSC-U 926 0x800507e0-0x80050af8.
// Draw weapon and wumpa fruit in HUD
// Josjis Movement: the game's own item box and icon, moved down to the SKILL
// button. Moving both by the same amount keeps how every item sits in, or
// pokes out of, the box.
void Josjis_DrawSkillBox(struct Driver *d, struct UiElement2D *hud)
{
	const int pos = Josjis_SkillPos(1);
	// Where the box's middle is in the retail one-player HUD.
	const int dx = ((pos >> 16) * SCREEN_WIDTH) / 1000 - 256;
	const int dy = ((pos & 0xffff) * 216) / 1000 - 20;

	if (d->heldItemID == UI_WEAPON_ITEM_NONE)
	{
		return;
	}

	// The first one drawn ends up in front.
	UI_Weapon_DrawSelf(hud[UI_HUD_SLOT_WEAPON].x + dx, hud[UI_HUD_SLOT_WEAPON].y + dy, hud[UI_HUD_SLOT_WEAPON].scale, d);
}

// A thin orange frame over a see-through fill, with no drop shadow.
static void Josjis_DrawPlate(RECT *box, uint32_t *ot)
{
	// The first one drawn ends up in front.
	RECTMENU_DrawOuterRect_LowLevel(box, 1, 1, MakeColor(0xff, 0x8c, 0x00), 0, ot);
	CTR_Box_DrawClearBox(box, (Color *)&sdata->DrawSolidBoxData[2], 0, ot);
}

// START and REM in the game's own lettering.
void Josjis_DrawTouchPlates(void)
{
	struct GameTracker *gGT = sdata->gGT;
	const int flags = Josjis_SkillPos(0);
	RECT box;

	DecalFont_DrawLine("START", 179, 6, FONT_BIG, JUSTIFY_CENTER | ((flags & 2) ? WHITE : ORANGE));
	DecalFont_DrawLine("BRAKE", 271, 194, FONT_BIG, JUSTIFY_CENTER | ((flags & 1) ? WHITE : ORANGE));

	box.x = 135;
	box.y = 4;
	box.w = 88;
	box.h = 21;
	Josjis_DrawPlate(&box, gGT->pushBuffer_UI.ptrOT);

	box.x = 196;
	box.y = 192;
	box.w = 150;
	box.h = 21;
	Josjis_DrawPlate(&box, gGT->pushBuffer_UI.ptrOT);
}

// The touch buttons of the menus, in the same style as START and BRAKE.
void Ctrds_DrawMenuPlates(void)
{
	// x positions and widths match menuPlate() in CTRTouchOverlay.
	static const struct
	{
		int bit;
		char *text;
		s16 x, y, w, h;
		int font;
	} plates[2] = {
	    // BACK sits below the main menu box and its shadow.
	    {1, "BACK", 438, 198, 68, 16, FONT_SMALL},
	    // Small: the level select title leaves little room in this corner.
	    {2, "START", 438, 4, 68, 16, FONT_SMALL},
	};
	struct GameTracker *gGT = sdata->gGT;
	const int flags = Ctrds_MenuPlates();
	RECT box;

	for (int i = 0; i < 2; i++)
	{
		// The adventure garage only reads confirm and back, so no START there.
		if (((flags & plates[i].bit) == 0) || ((plates[i].bit == 2) && (gGT->levelID == ADVENTURE_GARAGE)))
		{
			continue;
		}

		DecalFont_DrawLine(plates[i].text, (s16)(plates[i].x + plates[i].w / 2), (s16)(plates[i].y + 4), plates[i].font,
		                   JUSTIFY_CENTER | ((flags & (plates[i].bit << 4)) ? WHITE : ORANGE));

		box.x = plates[i].x;
		box.y = plates[i].y;
		box.w = plates[i].w;
		box.h = plates[i].h;
		Josjis_DrawPlate(&box, gGT->pushBuffer_UI.ptrOT);

		// A short shadow, added after the plate so it ends up behind it.
		Color shadow = {.self = 0};
		box.x += 3;
		box.y += 2;
		CTR_Box_DrawClearBox(&box, &shadow, 0, gGT->pushBuffer_UI.ptrOT);
	}
}

void UI_Weapon_DrawSelf(s16 posX, s16 posY, s16 scale, struct Driver *d)

{
	u32 characterID;
	int itemID;
	int iconID;
	SVec2 pos;

	struct GameTracker *gGT = sdata->gGT;
	itemID = d->heldItemID;

	// If you do have "no weapon icon"
	if (itemID == UI_WEAPON_ITEM_NONE)
	{
		return;
	}

	// If you are not shuffling through weapon roulette
	if (itemID != UI_WEAPON_ITEM_ROULETTE)
	{
		iconID = itemID + UI_WEAPON_ICON_BASE;
		sdata->s_spacebar[0] = d->numHeldItems + '0';

		// character ID
		characterID = data.characterIDs[d->driverID];

		// if mask item
		if (itemID == UI_WEAPON_ITEM_MASK)
		{
			// Crash, Coco, Pura, Polar, NO Penta
			u32 goodMaskCharacterBits = UI_WEAPON_MASK_GOOD_CHARACTER_BITS;

			// This is a bad guy, change icon to Uka
			if (((goodMaskCharacterBits >> characterID) & 1) == 0)
			{
				iconID = UI_WEAPON_MASK_UKA_ICON;
			}
		}

		if ((d->numWumpas >= DRIVER_WUMPA_JUICED_COUNT) &&

		    // TNT, Potion, Shield
		    (((u32)(itemID - UI_WEAPON_ITEM_TNT) < 2) || (itemID == UI_WEAPON_ITEM_SHIELD)))
		{
			iconID = itemID + UI_WEAPON_JUICED_ICON_BASE;
		}

		// make weapon flicker
		if (((d->noItemTimer) != 0) && ((gGT->timer & 1) == 0))
		{
			return;
		}

		// If this weapon has a quantity (3 missiles)
		if (d->numHeldItems != 0)
		{
			// Draw the number near the weapon icon to show how many
			DecalFont_DrawLine(sdata->s_spacebar, (int)posX, (int)posY, UI_WEAPON_QUANTITY_FONT, UI_WEAPON_QUANTITY_FLAGS);
		}
	}

	// if roulette shuffle
	else
	{
		itemID = 0;
		pos.x = posX;
		pos.y = posY;

		// If game is not paused
		if ((gGT->gameMode1 & PAUSE_ALL) == 0)
		{
			// random item
			itemID = rand();

			// If you're not in Battle Mode
			if ((gGT->gameMode1 & BATTLE_MODE) == 0)
			{
				itemID = itemID % UI_WEAPON_ROULETTE_RACING_COUNT;

				// replace spring with turbo
				if (itemID == UI_WEAPON_ITEM_SPRING)
				{
					goto LAB_800508ec;
				}
			}

			// if Battle Mode
			else
			{
				itemID = itemID % UI_WEAPON_ROULETTE_BATTLE_COUNT;

				// replace spring
				if (itemID == UI_WEAPON_ITEM_SPRING)
				{
				LAB_800508ec:
					itemID = UI_WEAPON_ITEM_TURBO;
				}

				// replace clock
				else if (itemID == UI_WEAPON_ITEM_CLOCK)
				{
					itemID = UI_WEAPON_ITEM_BOMB;
				}

				// replace warpball
				else if (itemID == UI_WEAPON_ITEM_WARPBALL)
				{
					itemID = UI_WEAPON_ITEM_TNT;
				}
			}

			// only change icon once per 2 frames,
			// take advantage of unused padding
		}

		// if timer is not finished
		if (d->PickupTimeboxHUD.cooldown != 0)
		{
			UI_Lerp2D_HUD(pos.v, d->PickupTimeboxHUD.startX, d->PickupTimeboxHUD.startY, (int)posX, (int)posY, d->PickupTimeboxHUD.cooldown,
			              UI_WEAPON_ROULETTE_LERP_FRAMES);

			// subtract one from timer
			d->PickupTimeboxHUD.cooldown--;
		}

		iconID = itemID + UI_WEAPON_ICON_BASE;

		posX = pos.x;
		posY = pos.y;
	}

	DecalHUD_DrawWeapon(
	    // pointer to icon, from array of icon pointers
	    gGT->ptrIcons[iconID],

	    (int)posX, (int)posY,

	    // PrimMem
	    &gGT->backBuffer->primMem,

	    // OTMem
	    gGT->pushBuffer_UI.ptrOT,

	    TRANS_50_DECAL, (int)scale, 1);

	return;
}

// NOTE(aalhendi): ASM-verified NTSC-U 926 0x80050af8-0x80050c20.
void UI_Weapon_DrawBG(s16 posX, s16 posY, s16 scale, struct Driver *d)
{
	struct GameTracker *gGT = sdata->gGT;

	// reduce frame timer until it hits zero (unused?)
	if (d->BattleHUD.juicedUpCooldown != 0)
	{
		d->BattleHUD.juicedUpCooldown--;
	}

	int scaleInt = (int)scale;

	// wumpaShineTheta (given to sine)
#if defined(CTR_NATIVE)
	// Same per-frame step problem as the pickup spin.
	sdata->wumpaShineTheta += (s16)Ctrds_ScaleStep(UI_WEAPON_BG_SHINE_THETA_STEP);
#else
	sdata->wumpaShineTheta += UI_WEAPON_BG_SHINE_THETA_STEP;
#endif

	int shineScale = scaleInt * UI_WEAPON_BG_SHINE_SCALE_MUL >> UI_WEAPON_BG_SHINE_SCALE_SHIFT;

	for (int i = 0; i < UI_WEAPON_BG_SHINE_COUNT; i++)
	{
		UI_WeaponBG_DrawShine(

		    // Weapon Roulette background (shine)
		    gGT->ptrIcons[UI_WEAPON_BG_SHINE_ICON_INDEX],

		    (int)posX, (int)posY,

		    // pointer to PrimMem struct
		    &gGT->backBuffer->primMem,

		    // pointer to OTMem
#if defined(CTR_NATIVE)
		    // NOTE(ctrds): this juiced-up shine is the one HUD element retail
		    // draws through the per-driver world push buffer instead of the UI
		    // one. The panel redirect moves the UI ordering table, so left as
		    // it was the shine stayed behind on the main screen while the
		    // weapon and fruit it belongs to moved to the panel.
		    // Entry 3 rather than the base: the ordering table is drawn from the
		    // highest entry down, so a higher index lands behind. At the base the
		    // shine covered the fruit and the weapon it is meant to sit behind.
		    // Entry 4 is the head of the UI walk, so it is drawn first and lands
		    // behind everything else in the HUD -- including the fruit and the
		    // weapon the shine belongs to. Entry 3 was still in front of them.
		    Ctrds_Enabled() ? &gGT->pushBuffer_UI.ptrOT[4] : gGT->pushBuffer[d->driverID].ptrOT,
#else
		    gGT->pushBuffer[d->driverID].ptrOT,
#endif

		    UI_WEAPON_BG_SHINE_TRANSPARENCY_BASE + i, scaleInt, shineScale, UI_WEAPON_BG_SHINE_COLOR);
	}

	return;
}
