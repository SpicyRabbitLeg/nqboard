package com.mx.nqboard.factor.service.impl;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.mx.nqboard.common.core.exception.CheckedException;
import com.mx.nqboard.factor.api.entity.FactorInfoEntity;
import com.mx.nqboard.factor.mapper.FactorInfoMapper;
import com.mx.nqboard.factor.service.FactorInfoService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * <p>
 * 因子定义管理 服务实现类
 * </p>
 *
 * @author SpicyRabbitLeg
 * @date 2026/10/17
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FactorInfoServiceImpl extends ServiceImpl<FactorInfoMapper, FactorInfoEntity>
		implements FactorInfoService {

	@Override
	public Page<FactorInfoEntity> pageFactorInfos(Page<FactorInfoEntity> page, FactorInfoEntity query) {
		// 1. 仅分页查询 id（覆盖索引，避免深分页全量回表）
		LambdaQueryWrapper<FactorInfoEntity> idWrapper = buildQueryWrapper(query).select(FactorInfoEntity::getId);
		if (CollUtil.isEmpty(page.orders())) {
			// 无用户排序时的稳定兜底，保证分页不重不漏
			idWrapper.orderByDesc(FactorInfoEntity::getId);
		}
		Page<FactorInfoEntity> idPage = this.page(page, idWrapper);
		List<Long> ids = idPage.getRecords().stream().map(FactorInfoEntity::getId).toList();
		if (CollUtil.isEmpty(ids)) {
			// 空页短路，不发起第二次查询
			idPage.setRecords(Collections.emptyList());
			return idPage;
		}
		// 2. 按本页 id 批量查详情（listByIds 即 WHERE id IN）
		Map<Long, FactorInfoEntity> detailMap = this.listByIds(ids)
			.stream()
			.collect(Collectors.toMap(FactorInfoEntity::getId, Function.identity()));
		// 3. IN 不保序，必须按 id 页顺序内存回填
		idPage.setRecords(ids.stream().map(detailMap::get).filter(Objects::nonNull).toList());
		return idPage;
	}

	@Override
	public Boolean saveFactorInfo(FactorInfoEntity factorInfo) {
		checkCodeUnique(factorInfo);
		return this.save(factorInfo);
	}

	@Override
	public Boolean updateFactorInfo(FactorInfoEntity factorInfo) {
		checkCodeUnique(factorInfo);
		return this.updateById(factorInfo);
	}

	@Override
	public Boolean removeFactorInfos(Long[] ids) {
		return this.removeBatchByIds(CollUtil.toList(ids));
	}

	/**
	 * 过滤条件单一来源：分页 id 查询、详情查询、count 三者共用
	 * @param query 查询条件
	 * @return 查询构造器
	 */
	private LambdaQueryWrapper<FactorInfoEntity> buildQueryWrapper(FactorInfoEntity query) {
		return Wrappers.<FactorInfoEntity>lambdaQuery()
			.like(StrUtil.isNotBlank(query.getFactorCode()), FactorInfoEntity::getFactorCode, query.getFactorCode())
			.like(StrUtil.isNotBlank(query.getFactorName()), FactorInfoEntity::getFactorName, query.getFactorName())
			.eq(StrUtil.isNotBlank(query.getFactorType()), FactorInfoEntity::getFactorType, query.getFactorType())
			.eq(StrUtil.isNotBlank(query.getStatus()), FactorInfoEntity::getStatus, query.getStatus());
	}

	/**
	 * 因子编码查重（排除自身）
	 * @param factorInfo 因子定义实体
	 */
	private void checkCodeUnique(FactorInfoEntity factorInfo) {
		long cnt = this.lambdaQuery()
			.eq(FactorInfoEntity::getFactorCode, factorInfo.getFactorCode())
			.ne(factorInfo.getId() != null, FactorInfoEntity::getId, factorInfo.getId())
			.count();
		if (cnt > 0) {
			throw new CheckedException("因子编码已存在: " + factorInfo.getFactorCode());
		}
	}

}
