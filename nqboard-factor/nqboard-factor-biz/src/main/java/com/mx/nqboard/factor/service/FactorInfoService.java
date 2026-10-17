package com.mx.nqboard.factor.service;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.IService;
import com.mx.nqboard.factor.api.entity.FactorInfoEntity;

/**
 * <p>
 * 因子定义管理 服务类
 * </p>
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
public interface FactorInfoService extends IService<FactorInfoEntity> {

	/**
	 * 分页查询因子定义（先查 id 再 id in 查详情，避免深分页回表）
	 * @param page 分页对象
	 * @param query 查询条件
	 * @return 分页对象
	 */
	Page<FactorInfoEntity> pageFactorInfos(Page<FactorInfoEntity> page, FactorInfoEntity query);

	/**
	 * 新增因子定义（编码查重）
	 * @param factorInfo 因子定义实体
	 * @return 是否成功
	 */
	Boolean saveFactorInfo(FactorInfoEntity factorInfo);

	/**
	 * 修改因子定义（编码查重）
	 * @param factorInfo 因子定义实体
	 * @return 是否成功
	 */
	Boolean updateFactorInfo(FactorInfoEntity factorInfo);

	/**
	 * 批量删除因子定义
	 * @param ids 因子id列表
	 * @return 是否成功
	 */
	Boolean removeFactorInfos(Long[] ids);

}
