/* Lua 引擎桩：nds4droid 前端不使用 Lua 脚本，这里提供空实现，
   以便在没有 Lua 5.1 源码的情况下链接通过。 */
#include "types.h"
#include "lua-engine.h"

void OpenLuaContext(int uid, void(*print)(int, const char*), void(*onstart)(int), void(*onstop)(int, bool)) { (void)uid;(void)print;(void)onstart;(void)onstop; }
void RunLuaScriptFile(int uid, const char* filename) { (void)uid;(void)filename; }
void StopLuaScript(int uid) { (void)uid; }
void RequestAbortLuaScript(int uid, const char* message) { (void)uid;(void)message; }
void CloseLuaContext(int uid) { (void)uid; }
bool AnyLuaActive() { return false; }
void CallRegisteredLuaFunctions(LuaCallID calltype) { (void)calltype; }
void CallRegistered3dEvent(int which, void* arg) { (void)which;(void)arg; }
void CallRegisteredLuaSaveFunctions(int savestateNumber, LuaSaveData& saveData) { (void)savestateNumber;(void)saveData; }
void CallRegisteredLuaLoadFunctions(int savestateNumber, const LuaSaveData& saveData) { (void)savestateNumber;(void)saveData; }
void CallRegisteredLuaMenuHandlers(PlatformMenuItem menuItem) { (void)menuItem; }
void StopAllLuaScripts() {}
void RestartAllLuaScripts() {}
void EnableStopAllLuaScripts(bool enable) { (void)enable; }
void DontWorryLua() {}
void CallRegisteredLuaMemHook_LuaMatch(unsigned int address, int size, unsigned int value, LuaMemHookType hookType) { (void)address;(void)size;(void)value;(void)hookType; }
