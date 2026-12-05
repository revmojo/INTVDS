#ifndef INTVDS_EXT_H
#define INTVDS_EXT_H
/*
	INTVDS extension to FreeIntv (GPLv2 or later, same as FreeIntv).

	Lets a host app feed the 12-key keypad directly, without going through
	the libretro joypad or pointer paths. Intended for a frontend that draws
	its own keypad (for example on a second screen) and calls these from any
	thread. Values are read once per retro_run().
*/

#ifdef __cplusplus
extern "C" {
#endif

/* Raw hand-controller code for player 0 or 1 (libretro port numbering,
   so the core's Select-swap still applies). Use the K_* codes from
   controller.h (K_1 = 0x81 ... K_E = 0x28). 0 means "no key held".
   While non-zero it replaces that player's disc/button state for the
   frame, because the real hardware cannot read keypad and disc together. */
void freeintv_set_keypad_raw(unsigned player, unsigned code);

/* Convenience: index 0-11 in keypad order 1,2,3,4,5,6,7,8,9,Clear,0,Enter.
   Any other index (for example -1) releases the keypad. */
void freeintv_set_keypad_index(unsigned player, int index);

/* Returns 1 so a host can check at runtime (dlsym) that the patch is present. */
int freeintv_ext_version(void);

#ifdef __cplusplus
}
#endif

#endif
