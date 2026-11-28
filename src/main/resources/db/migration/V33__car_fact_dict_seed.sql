-- =============================================================================
-- 11-28-car-facts-p0：参数字典种子（规范键 / 别名 / 维度 / 决策权重）
--
-- 原则：
--  - canonical_key 直接使用官网清洗后的 param_key（避免一次额外改名）；
--  - aliases 只收「同义/带单位后缀」的键，不跨语义合并；
--  - dimension=NONE 表示可展示、不参与性价比评分；
--  - decision_weight 为维度内相对权重（0~1），未收录的键按 NONE 处理。
-- 未收录键仍可由事实服务查询/展示，只是不参与评分（coverage 会暴露 dict 缺口）。
-- =============================================================================

insert into sparkora_car_param_dict
    (canonical_key, display_name, aliases, unit, value_type, dimension, decision_weight, applies_to)
values
-- ---------- RANGE：续航与能耗 ----------
('CLTC纯电续驶里程','CLTC纯电续驶里程','["CLTC工况纯电续驶里程","CLTC综合工况纯电续驶里程","CLTC纯电续驶里程（km）","CLTC综合工况纯电续驶里程（km）"]','km','NUMBER','RANGE',1.000,'ALL'),
('电池电量','电池电量','["电池容量"]','kWh','NUMBER','RANGE',0.800,'ALL'),
('NEDC亏电油耗','NEDC亏电油耗','["NEDC综合工况亏电油耗","NEDC亏电油耗（L/100km）","NEDC综合工况亏电油耗（L/100km）"]','L/100km','NUMBER','RANGE',0.600,'DM'),
('电池类型','电池类型',null,null,'STRING','NONE',null,'ALL'),

-- ---------- POWER：动力 ----------
('0~100km/h加速时间','0-100km/h 加速','["0-100km/h加速时间","零百加速"]','s','NUMBER','POWER',1.000,'ALL'),
('后电机最大功率','后电机最大功率',null,'kW','NUMBER','POWER',0.800,'ALL'),
('前电机最大功率','前电机最大功率',null,'kW','NUMBER','POWER',0.500,'ALL'),
('后电机最大扭矩','后电机最大扭矩',null,'N·m','NUMBER','POWER',0.400,'ALL'),
('前电机最大扭矩','前电机最大扭矩',null,'N·m','NUMBER','POWER',0.300,'ALL'),
('最大车速','最高车速','["最高车速"]','km/h','NUMBER','POWER',0.400,'ALL'),
('驱动型式','驱动型式','["驱动方式"]',null,'STRING','POWER',0.800,'ALL'),
('iTAC智能扭矩控制系统','iTAC 智能扭矩控制',null,null,'ENUM','POWER',0.200,'ALL'),
('全地形识别','全地形识别',null,null,'ENUM','POWER',0.200,'ALL'),

-- ---------- SPACE：空间 ----------
('长×宽×高','车身尺寸','["车身尺寸"]','mm','STRING','SPACE',1.000,'ALL'),
('轴距','轴距',null,'mm','NUMBER','SPACE',0.800,'ALL'),
('后备厢容积','后备厢容积','["行李厢容积"]','L','STRING','SPACE',0.600,'ALL'),
('前备厢容积','前备厢容积',null,'L','NUMBER','SPACE',0.300,'ALL'),
('座椅布局','座椅布局',null,null,'STRING','SPACE',0.600,'ALL'),
('最小转弯半径','最小转弯半径',null,'m','NUMBER','SPACE',0.100,'ALL'),

-- ---------- ADAS：智驾与安全 ----------
('“天神之眼”辅助驾驶系统','天神之眼辅助驾驶',null,null,'ENUM','ADAS',1.000,'ALL'),
('激光雷达','激光雷达',null,null,'NUMBER','ADAS',1.000,'ALL'),
('毫米波雷达','毫米波雷达',null,null,'NUMBER','ADAS',0.400,'ALL'),
('驾驶辅助摄像头','驾驶辅助摄像头',null,null,'NUMBER','ADAS',0.300,'ALL'),
('城市领航辅助','城市领航辅助',null,null,'ENUM','ADAS',0.900,'ALL'),
('高快领航辅助','高快领航辅助',null,null,'ENUM','ADAS',0.600,'ALL'),
('自适应巡航','自适应巡航',null,null,'ENUM','ADAS',0.400,'ALL'),
('车道巡航辅助','车道巡航辅助',null,null,'ENUM','ADAS',0.400,'ALL'),
('拨杆变道','拨杆变道',null,null,'ENUM','ADAS',0.300,'ALL'),
('自动紧急制动','自动紧急制动',null,null,'ENUM','ADAS',0.800,'ALL'),
('前方横向碰撞制动','前方横向碰撞制动',null,null,'ENUM','ADAS',0.500,'ALL'),
('后方横向碰撞制动','后方横向碰撞制动',null,null,'ENUM','ADAS',0.500,'ALL'),
('低速紧急制动','低速紧急制动',null,null,'ENUM','ADAS',0.400,'ALL'),
('紧急转向辅助（ESA）*','紧急转向辅助 ESA',null,null,'ENUM','ADAS',0.500,'ALL'),
('自动紧急转向（AES）*','自动紧急转向 AES',null,null,'ENUM','ADAS',0.600,'ALL'),
('盲区监测','盲区监测',null,null,'ENUM','ADAS',0.400,'ALL'),
('车道偏离辅助','车道偏离辅助',null,null,'ENUM','ADAS',0.400,'ALL'),
('邻车靠近避让','邻车靠近避让',null,null,'ENUM','ADAS',0.200,'ALL'),
('开门安全提醒','开门安全提醒',null,null,'ENUM','ADAS',0.200,'ALL'),
('泊车辅助','泊车辅助',null,null,'ENUM','ADAS',0.400,'ALL'),
('遥控泊车辅助','遥控泊车辅助',null,null,'ENUM','ADAS',0.300,'ALL'),
('下车泊入','下车泊入',null,null,'ENUM','ADAS',0.200,'ALL'),
('高清全景影像','高清全景影像',null,null,'ENUM','ADAS',0.300,'ALL'),
('五路行车记录仪','五路行车记录仪',null,null,'ENUM','ADAS',0.200,'ALL'),
('前后一体侧安全气帘','侧安全气帘',null,null,'ENUM','ADAS',0.500,'ALL'),
('主驾正面安全气囊','主驾正面安全气囊',null,null,'ENUM','ADAS',0.300,'ALL'),
('副驾正面安全气囊','副驾正面安全气囊',null,null,'ENUM','ADAS',0.300,'ALL'),
('前排座椅侧安全气囊','前排座椅侧安全气囊',null,null,'ENUM','ADAS',0.300,'ALL'),
('后排座椅侧安全气囊','后排座椅侧安全气囊',null,null,'ENUM','ADAS',0.300,'ALL'),
('前排远端侧安全气囊','前排远端侧安全气囊',null,null,'ENUM','ADAS',0.300,'ALL'),
('TPMS胎压监测系统','胎压监测',null,null,'ENUM','ADAS',0.200,'ALL'),
('AVH自动驻车系统','自动驻车',null,null,'ENUM','ADAS',0.100,'ALL'),

-- ---------- COMFORT：舒适与座舱 ----------
('云辇-A 智能空气车身控制系统','云辇-A 智能空气车身控制',null,null,'ENUM','COMFORT',1.000,'ALL'),
('云辇-C 智能阻尼车身控制系统','云辇-C 智能阻尼车身控制',null,null,'ENUM','COMFORT',0.600,'ALL'),
('前悬架类型','前悬架类型',null,null,'ENUM','COMFORT',0.500,'ALL'),
('后悬架类型','后悬架类型',null,null,'ENUM','COMFORT',0.500,'ALL'),
('智能座舱高阶版-DiLink 300','DiLink 300 智能座舱',null,null,'ENUM','COMFORT',0.600,'ALL'),
('智能座舱高阶版-DiLink 100','DiLink 100 智能座舱',null,null,'ENUM','COMFORT',0.400,'ALL'),
('30英寸巨幕屏','30 英寸巨幕屏',null,null,'ENUM','COMFORT',0.500,'ALL'),
('15.6英寸智慧生态屏','15.6 英寸智慧生态屏',null,null,'ENUM','COMFORT',0.300,'ALL'),
('26英寸W-HUD抬头显示*','26 英寸 W-HUD',null,null,'ENUM','COMFORT',0.400,'ALL'),
('35.4英寸一体式远端星环屏','35.4 英寸远端星环屏',null,null,'ENUM','COMFORT',0.400,'ALL'),
('一体式智能冷暖冰箱','车载冰箱',null,null,'ENUM','COMFORT',0.400,'ALL'),
('帝瓦雷智能音响系统','帝瓦雷音响',null,null,'ENUM','COMFORT',0.600,'ALL'),
('DiSound品牌音响','DiSound 品牌音响',null,null,'ENUM','COMFORT',0.300,'ALL'),
('双层夹胶隔音玻璃','双层夹胶隔音玻璃',null,null,'ENUM','COMFORT',0.300,'ALL'),
('智能主动式香氛系统','智能香氛',null,null,'ENUM','COMFORT',0.300,'ALL'),
('主驾座椅功能','主驾座椅功能',null,null,'STRING','COMFORT',0.500,'ALL'),
('副驾座椅功能','副驾座椅功能',null,null,'STRING','COMFORT',0.400,'ALL'),
('主驾座椅通风加热按摩','主驾座椅通风加热按摩',null,null,'ENUM','COMFORT',0.400,'ALL'),
('副驾座椅通风加热按摩','副驾座椅通风加热按摩',null,null,'ENUM','COMFORT',0.300,'ALL'),
('后排座椅通风加热按摩','后排座椅通风加热按摩',null,null,'ENUM','COMFORT',0.400,'ALL'),
('主驾零重力座椅','主驾零重力座椅',null,null,'ENUM','COMFORT',0.500,'ALL'),
('副驾零重力座椅','副驾零重力座椅',null,null,'ENUM','COMFORT',0.400,'ALL'),
('主驾躺赢座椅','主驾躺赢座椅',null,null,'ENUM','COMFORT',0.300,'ALL'),
('NAPPA真皮座椅','NAPPA 真皮座椅',null,null,'ENUM','COMFORT',0.400,'ALL'),
('双温区自动恒温空调','双温区自动空调',null,null,'ENUM','COMFORT',0.200,'ALL'),
('后排独立出风口','后排独立出风口',null,null,'ENUM','COMFORT',0.200,'ALL'),
('全景天幕','全景天幕',null,null,'ENUM','COMFORT',0.300,'ALL'),
('20英寸低风阻轮毂','20 英寸低风阻轮毂',null,null,'ENUM','COMFORT',0.200,'ALL'),
('21英寸星璇轮毂','21 英寸星璇轮毂',null,null,'ENUM','COMFORT',0.300,'ALL'),
('轮胎规格','轮胎规格',null,null,'STRING','COMFORT',0.200,'ALL'),
('品牌轮胎','品牌轮胎',null,null,'ENUM','COMFORT',0.100,'ALL'),
('自动防眩目内后视镜','自动防眩目内后视镜',null,null,'ENUM','COMFORT',0.100,'ALL'),
('方向盘加热','方向盘加热',null,null,'ENUM','COMFORT',0.200,'ALL'),
('多色渐变氛围灯','多色氛围灯',null,null,'ENUM','COMFORT',0.200,'ALL'),
('车载K歌娱乐系统','车载 K 歌',null,null,'ENUM','COMFORT',0.200,'ALL'),
('魔方全景声2.0','魔方全景声 2.0',null,null,'ENUM','COMFORT',0.300,'ALL'),
('头枕扬声器','头枕扬声器',null,null,'ENUM','COMFORT',0.200,'ALL'),
('车载ETC','车载 ETC',null,null,'ENUM','COMFORT',0.100,'ALL'),
('5G网络连接','5G 网络',null,null,'ENUM','COMFORT',0.200,'ALL'),
('整车OTA智能远程升级','整车 OTA',null,null,'ENUM','COMFORT',0.200,'ALL'),
('哨兵模式','哨兵模式',null,null,'ENUM','COMFORT',0.200,'ALL'),
('遥控驾驶/启动','遥控驾驶/启动',null,null,'ENUM','COMFORT',0.200,'ALL'),
('手机蓝牙无感车钥匙','手机蓝牙无感车钥匙',null,null,'ENUM','COMFORT',0.200,'ALL'),
('手机云钥匙','手机云钥匙',null,null,'ENUM','COMFORT',0.100,'ALL'),
('前排50W手机无线快充','前排 50W 无线快充',null,null,'ENUM','COMFORT',0.200,'ALL'),
('电动开合前备厢','电动开合前备厢',null,null,'ENUM','COMFORT',0.200,'ALL'),
('后备厢电动开启','后备厢电动开启',null,null,'ENUM','COMFORT',0.200,'ALL'),
('四门车窗一键升降带防夹功能','四门车窗一键升降',null,null,'ENUM','COMFORT',0.100,'ALL'),
('高效过滤器','高效过滤器',null,null,'ENUM','COMFORT',0.100,'ALL'),
('高温杀菌','高温杀菌',null,null,'ENUM','COMFORT',0.100,'ALL')
on conflict (canonical_key) do nothing;
